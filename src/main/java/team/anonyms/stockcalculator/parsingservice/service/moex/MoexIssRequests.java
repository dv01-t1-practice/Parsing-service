package team.anonyms.stockcalculator.parsingservice.service.moex;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.TimeoutException;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import team.anonyms.stockcalculator.parsingservice.exception.MarketDataUnavailableException;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * Executes ISS requests with a deadline for the whole response, including its body.
 * The read timeout of the REST client covers only waiting for response headers: a connection that stalls
 * in the middle of the body would otherwise hang the request for minutes.
 */
@ApplicationScoped
public class MoexIssRequests {
    private final Duration requestTimeout;

    public MoexIssRequests(@ConfigProperty(name = "moex.iss.request-timeout", defaultValue = "PT15S") Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /**
     * Blocks the calling thread, so it must not be invoked from an I/O thread
     *
     * @param description what is requested, for the error message
     * @throws MarketDataUnavailableException if the request fails or does not complete in time
     */
    public JsonNode execute(String description, Supplier<Uni<JsonNode>> request) {
        try {
            return request.get().await().atMost(requestTimeout);
        } catch (TimeoutException e) {
            throw new MarketDataUnavailableException(
                    "MOEX ISS has not responded in " + requestTimeout.toSeconds() + " seconds: " + description,
                    e
            );
        } catch (RuntimeException e) {
            throw new MarketDataUnavailableException(
                    "Request to MOEX ISS failed: " + description + "; error=" + e.getMessage(),
                    e
            );
        }
    }
}
