package team.anonyms.stockcalculator.parsingservice.service.moex;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.TimeoutException;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import team.anonyms.stockcalculator.parsingservice.exception.MarketDataUnavailableException;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Executes every request to MOEX ISS. About 4 % of new connections to MOEX are never established, whatever the pace of
 * requests; waiting longer does not help, a new connection does. Every request opens its own connection (see
 * {@code keep-alive-enabled} of the {@code moex-iss} client). So:
 * <ul>
 *     <li>a failed attempt is repeated with a new connection after a growing random pause, up to
 *     {@code moex.iss.max-attempts} attempts. Requests to ISS only read data, so repeating them is safe. An answer of
 *     MOEX that a repeat cannot change, such as 404, is not repeated;</li>
 *     <li>requests wait in one queue: one is made at a time, in the order they come, and each starts at least
 *     {@code moex.iss.min-request-interval} after the previous one has started. So the service never sends MOEX bursts of
 *     connections;</li>
 *     <li>every attempt has a deadline for the whole response, including its body. The read timeout of the REST client
 *     limits only each wait for data, so a response that keeps trickling in would otherwise hold the queue.</li>
 * </ul>
 */
@Slf4j
@ApplicationScoped
public class MoexIssRequests {
    /**
     * Pauses between attempts grow twice with every attempt, but no more than this many times
     */
    private static final int MAX_PAUSE_DOUBLINGS = 5;

    private final Duration requestTimeout;
    private final int maxAttempts;
    private final Duration retryDelay;
    private final long minRequestIntervalNanos;
    private final Time time;

    /**
     * The queue of requests. It is fair, so requests are made in the order they come.
     */
    private final ReentrantLock queue = new ReentrantLock(true);
    /**
     * {@link Time#nanoTime()} of the start of the previous request. Guarded by {@link #queue}.
     */
    private long previousRequestStartedAt;

    @Inject
    public MoexIssRequests(
            @ConfigProperty(name = "moex.iss.request-timeout", defaultValue = "PT8S") Duration requestTimeout,
            @ConfigProperty(name = "moex.iss.max-attempts", defaultValue = "4") int maxAttempts,
            @ConfigProperty(name = "moex.iss.retry-delay", defaultValue = "PT0.5S") Duration retryDelay,
            @ConfigProperty(name = "moex.iss.min-request-interval", defaultValue = "PT0.3S") Duration minRequestInterval
    ) {
        this(requestTimeout, maxAttempts, retryDelay, minRequestInterval, Time.SYSTEM);
    }

    MoexIssRequests(
            Duration requestTimeout,
            int maxAttempts,
            Duration retryDelay,
            Duration minRequestInterval,
            Time time
    ) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("moex.iss.max-attempts must be at least 1; value=" + maxAttempts);
        }

        this.requestTimeout = requestTimeout;
        this.maxAttempts = maxAttempts;
        this.retryDelay = retryDelay;
        this.minRequestIntervalNanos = minRequestInterval.toNanos();
        this.time = time;
        this.previousRequestStartedAt = time.nanoTime() - minRequestIntervalNanos;
    }

    /**
     * Blocks the calling thread while the request waits for its turn and between attempts, so it must not be invoked
     * from an I/O thread
     *
     * @param description what is requested, for logs and the error message
     * @param request makes a new request every time it is called
     * @throws MarketDataUnavailableException if the last attempt fails, or an attempt fails in a way that a repeat
     * cannot change
     */
    public JsonNode execute(String description, Supplier<Uni<JsonNode>> request) {
        try {
            for (int attempt = 1; ; attempt++) {
                try {
                    JsonNode response = attempt(description, request);
                    if (attempt > 1) {
                        log.atInfo()
                                .setMessage("Repeated request to MOEX ISS has succeeded")
                                .addKeyValue("request", description)
                                .addKeyValue("attempt", attempt)
                                .log();
                    }

                    return response;
                } catch (RuntimeException e) {
                    if (attempt >= maxAttempts || !isRepeatable(e) || Thread.currentThread().isInterrupted()) {
                        throw failure(description, attempt, e);
                    }

                    Duration pause = pauseAfter(attempt);
                    log.atWarn()
                            .setMessage("Request to MOEX ISS has failed, it is repeated after a pause")
                            .addKeyValue("request", description)
                            .addKeyValue("attempt", attempt)
                            .addKeyValue("pauseMs", pause.toMillis())
                            .addKeyValue("error", errorOf(e))
                            .log();
                    time.sleep(pause);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MarketDataUnavailableException("Request to MOEX ISS is interrupted: " + description, e);
        }
    }

    /**
     * Waits for the turn of the request in the queue and makes it. The next request waits till this one ends.
     */
    private JsonNode attempt(String description, Supplier<Uni<JsonNode>> request) throws InterruptedException {
        queue.lockInterruptibly();
        try {
            long wait = previousRequestStartedAt + minRequestIntervalNanos - time.nanoTime();
            if (wait > 0) {
                time.sleep(Duration.ofNanos(wait));
            }
            previousRequestStartedAt = time.nanoTime();
            log.atDebug()
                    .setMessage("Request to MOEX ISS is made")
                    .addKeyValue("request", description)
                    .addKeyValue("waitedMs", Math.max(wait, 0) / 1_000_000)
                    .log();

            // Unlike await().atMost(), the deadline cancels the request, so its connection is closed
            return request.get()
                    .ifNoItem().after(requestTimeout).fail()
                    .await().indefinitely();
        } finally {
            queue.unlock();
        }
    }

    /**
     * Every failure is repeatable, except an HTTP error that MOEX would answer again: 4xx other than 408 and 429
     */
    static boolean isRepeatable(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
            if (cause instanceof WebApplicationException e && e.getResponse() != null) {
                int status = e.getResponse().getStatus();
                return status < 400 || status >= 500 || status == 408 || status == 429;
            }
        }

        return true;
    }

    /**
     * {@code retry-delay} after the first attempt, then twice and four times as long, each ±50 % at random, so that
     * repeats of several requests do not come in step
     */
    private Duration pauseAfter(int attempt) {
        long pauseMillis = retryDelay.toMillis() << Math.min(attempt - 1, MAX_PAUSE_DOUBLINGS);
        return Duration.ofMillis((long) (pauseMillis * ThreadLocalRandom.current().nextDouble(0.5, 1.5)));
    }

    private MarketDataUnavailableException failure(String description, int attempts, RuntimeException e) {
        return new MarketDataUnavailableException(
                "Request to MOEX ISS failed" + (attempts > 1 ? " after " + attempts + " attempts" : "") + ": "
                        + description + "; error=" + errorOf(e),
                e
        );
    }

    private String errorOf(RuntimeException e) {
        return e instanceof TimeoutException
                ? "no response in " + requestTimeout.toMillis() + " ms"
                : e.getMessage();
    }

    /**
     * Source of time and of pauses, replaced in tests
     */
    interface Time {
        Time SYSTEM = new Time() {
            @Override
            public long nanoTime() {
                return System.nanoTime();
            }

            @Override
            public void sleep(Duration duration) throws InterruptedException {
                Thread.sleep(duration);
            }
        };

        long nanoTime();

        void sleep(Duration duration) throws InterruptedException;
    }
}
