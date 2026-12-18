package team.anonyms.stockcalculator.parsingservice.service.moex;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.netty.channel.ConnectTimeoutException;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.WebApplicationException;
import org.junit.jupiter.api.Test;
import team.anonyms.stockcalculator.parsingservice.exception.MarketDataUnavailableException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class MoexIssRequestsTest {
    private static final JsonNode RESPONSE = JsonNodeFactory.instance.objectNode().put("secid", "SU26238RMFS4");
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(8);
    private static final Duration RETRY_DELAY = Duration.ofMillis(500);

    private final FakeTime time = new FakeTime();

    @Test
    void requestThatFailsToConnectIsRepeated() {
        MoexIssRequests requests = requestsWithoutInterval(time);
        AtomicInteger attempts = new AtomicInteger();

        JsonNode response = requests.execute("search; isin=RU000A1038V6", () -> attempts.incrementAndGet() <= 2
                ? Uni.createFrom().failure(connectTimeout())
                : Uni.createFrom().item(RESPONSE));

        assertEquals(RESPONSE, response);
        assertEquals(3, attempts.get());
        // About 0.5 and 1 second, ±50 %
        assertEquals(2, time.pauses.size());
        assertBetween(time.pauses.get(0), 250, 750);
        assertBetween(time.pauses.get(1), 500, 1500);
    }

    @Test
    void requestFailsAfterLastAttempt() {
        MoexIssRequests requests = requestsWithoutInterval(time);
        AtomicInteger attempts = new AtomicInteger();

        MarketDataUnavailableException exception = assertThrows(
                MarketDataUnavailableException.class,
                () -> requests.execute("board security; secId=RU000A10DQB6; board=TQOY", () -> {
                    attempts.incrementAndGet();
                    return Uni.createFrom().failure(connectTimeout());
                })
        );

        assertEquals(4, attempts.get());
        assertEquals(
                "Request to MOEX ISS failed after 4 attempts: board security; secId=RU000A10DQB6; board=TQOY; "
                        + "error=io.netty.channel.ConnectTimeoutException: connection timed out after 2000 ms",
                exception.getMessage()
        );
        assertEquals(3, time.pauses.size());
        assertBetween(time.pauses.get(2), 1000, 3000);
    }

    @Test
    void clientErrorOfMoexIsNotRepeated() {
        MoexIssRequests requests = requestsWithoutInterval(time);
        AtomicInteger attempts = new AtomicInteger();

        MarketDataUnavailableException exception = assertThrows(
                MarketDataUnavailableException.class,
                () -> requests.execute("security; secId=UNKNOWN", () -> {
                    attempts.incrementAndGet();
                    return Uni.createFrom().failure(new WebApplicationException("Not Found", 404));
                })
        );

        assertEquals(1, attempts.get());
        assertEquals("Request to MOEX ISS failed: security; secId=UNKNOWN; error=Not Found", exception.getMessage());
        assertTrue(time.pauses.isEmpty());
    }

    @Test
    void serverErrorAndTooManyRequestsAreRepeated() {
        MoexIssRequests requests = requestsWithoutInterval(time);
        List<Uni<JsonNode>> answers = new ArrayList<>(List.of(
                Uni.createFrom().failure(new WebApplicationException("Service Unavailable", 503)),
                Uni.createFrom().failure(new WebApplicationException("Too Many Requests", 429)),
                Uni.createFrom().item(RESPONSE)
        ));

        assertEquals(RESPONSE, requests.execute("indicative rates", () -> answers.removeFirst()));
        assertTrue(answers.isEmpty());
    }

    @Test
    void stalledAttemptIsCancelledAndRepeated() {
        MoexIssRequests requests = new MoexIssRequests(Duration.ofMillis(50), 4, RETRY_DELAY, Duration.ZERO, time);
        AtomicBoolean stalledAttemptCancelled = new AtomicBoolean();
        AtomicInteger attempts = new AtomicInteger();

        JsonNode response = requests.execute("bondization; secId=SU26238RMFS4", () -> attempts.incrementAndGet() == 1
                ? Uni.createFrom().<JsonNode>emitter(emitter -> emitter.onTermination(() -> stalledAttemptCancelled.set(true)))
                : Uni.createFrom().item(RESPONSE));

        assertEquals(RESPONSE, response);
        assertEquals(2, attempts.get());
        assertTrue(stalledAttemptCancelled.get());
    }

    @Test
    void stalledRequestFailsWithItsDeadline() {
        MoexIssRequests requests = new MoexIssRequests(Duration.ofMillis(20), 2, RETRY_DELAY, Duration.ZERO, time);

        MarketDataUnavailableException exception = assertThrows(
                MarketDataUnavailableException.class,
                () -> requests.execute("search; isin=RU000A1038V6", () -> Uni.createFrom().nothing())
        );

        assertEquals(
                "Request to MOEX ISS failed after 2 attempts: search; isin=RU000A1038V6; error=no response in 20 ms",
                exception.getMessage()
        );
    }

    @Test
    void requestStartsNoSoonerThanIntervalAfterPreviousOne() {
        MoexIssRequests requests = new MoexIssRequests(
                REQUEST_TIMEOUT, 4, RETRY_DELAY, Duration.ofMillis(300), time
        );
        // Every response takes 100 ms
        Supplier<Uni<JsonNode>> request = () -> {
            time.now += Duration.ofMillis(100).toNanos();
            return Uni.createFrom().item(RESPONSE);
        };

        requests.execute("first", request);
        requests.execute("second", request);
        requests.execute("third", request);

        assertEquals(List.of(Duration.ofMillis(200), Duration.ofMillis(200)), time.pauses);

        // A request that comes later than the interval does not wait
        time.now += Duration.ofSeconds(1).toNanos();
        requests.execute("fourth", request);

        assertEquals(2, time.pauses.size());
    }

    @Test
    void repeatedAttemptWaitsForIntervalToo() {
        MoexIssRequests requests = new MoexIssRequests(
                REQUEST_TIMEOUT, 2, Duration.ofMillis(10), Duration.ofSeconds(1), time
        );
        AtomicInteger attempts = new AtomicInteger();

        requests.execute("search; isin=RU000A1038V6", () -> attempts.incrementAndGet() == 1
                ? Uni.createFrom().failure(connectTimeout())
                : Uni.createFrom().item(RESPONSE));

        // The pause after the failed attempt, then the rest of the interval since its start
        assertEquals(2, time.pauses.size());
        assertEquals(Duration.ofSeconds(1), time.pauses.get(0).plus(time.pauses.get(1)));
    }

    @Test
    void requestsGoOneAtATime() throws Exception {
        MoexIssRequests requests = new MoexIssRequests(
                REQUEST_TIMEOUT, 4, RETRY_DELAY, Duration.ofMillis(1), MoexIssRequests.Time.SYSTEM
        );
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        // Every response takes 20 ms; the request leaves the flight before its response is delivered
        Supplier<Uni<JsonNode>> request = () -> Uni.createFrom().emitter(emitter -> {
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            CompletableFuture.delayedExecutor(20, TimeUnit.MILLISECONDS).execute(() -> {
                inFlight.decrementAndGet();
                emitter.complete(RESPONSE);
            });
        });

        try (ExecutorService executor = Executors.newFixedThreadPool(6)) {
            List<Future<JsonNode>> responses = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                responses.add(executor.submit(() -> requests.execute("concurrent", request)));
            }

            for (Future<JsonNode> response : responses) {
                assertEquals(RESPONSE, response.get());
            }
        }

        assertEquals(1, maxInFlight.get());
    }

    @Test
    void interruptedRequestIsNotRepeated() {
        MoexIssRequests.Time interruptedTime = new FakeTime() {
            @Override
            public void sleep(Duration duration) throws InterruptedException {
                throw new InterruptedException();
            }
        };
        MoexIssRequests requests = requestsWithoutInterval(interruptedTime);
        AtomicInteger attempts = new AtomicInteger();

        MarketDataUnavailableException exception = assertThrows(
                MarketDataUnavailableException.class,
                () -> requests.execute("indicative rates", () -> {
                    attempts.incrementAndGet();
                    return Uni.createFrom().failure(connectTimeout());
                })
        );

        assertEquals(1, attempts.get());
        assertEquals("Request to MOEX ISS is interrupted: indicative rates", exception.getMessage());
        // Clears the flag, so it does not leak into other tests
        assertTrue(Thread.interrupted());
    }

    private static MoexIssRequests requestsWithoutInterval(MoexIssRequests.Time time) {
        return new MoexIssRequests(REQUEST_TIMEOUT, 4, RETRY_DELAY, Duration.ZERO, time);
    }

    /**
     * As the REST client reports a connection that has not been established in time
     */
    private static ProcessingException connectTimeout() {
        return new ProcessingException(new ConnectTimeoutException("connection timed out after 2000 ms"));
    }

    private static void assertBetween(Duration duration, long fromMillis, long toMillis) {
        assertTrue(
                duration.toMillis() >= fromMillis && duration.toMillis() < toMillis,
                () -> duration.toMillis() + " ms is not in [" + fromMillis + ", " + toMillis + ")"
        );
    }

    /**
     * Time passes only in pauses and when a test moves it, so tests do not wait
     */
    private static class FakeTime implements MoexIssRequests.Time {
        private final List<Duration> pauses = new ArrayList<>();
        private long now = 1_000_000_000L;

        @Override
        public long nanoTime() {
            return now;
        }

        @Override
        public void sleep(Duration duration) throws InterruptedException {
            pauses.add(duration);
            now += duration.toNanos();
        }
    }
}
