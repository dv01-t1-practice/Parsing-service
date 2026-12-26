package team.anonyms.stockcalculator.parsingservice.scheduling;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import team.anonyms.stockcalculator.parsingservice.dto.kafka.ParsingRequest;
import team.anonyms.stockcalculator.parsingservice.service.CurrencyRateService;
import team.anonyms.stockcalculator.parsingservice.service.SnapshotService;
import team.anonyms.stockcalculator.parsingservice.support.KafkaTestClient;
import team.anonyms.stockcalculator.parsingservice.support.ParsingInfrastructure;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
@QuarkusTestResource(value = ParsingInfrastructure.class, restrictToAnnotatedClass = true)
class ParsingIntegrationTest {
    @TestHTTPResource("/") URI baseUri;
    @ConfigProperty(name = "kafka.bootstrap.servers") String bootstrapServers;
    @Inject ObjectMapper mapper;
    @Inject SnapshotService snapshots;
    @Inject CurrencyRateService rates;
    @Inject CurrencySnapshotSchedulingTasks tasks;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void retrievesBondDescriptionByNormalizedIsin() throws Exception {
        JsonNode instrument = get("instrument/ru000a1038v6", 200);

        assertEquals("RU000A1038V6", instrument.required("isin").asText());
        assertEquals("SU26238RMFS4", instrument.required("secId").asText());
        assertFalse(instrument.required("shortName").asText().isBlank());
    }

    @ParameterizedTest
    @CsvSource({
            "instrument/RU000A1038V7, 400",
            "instrument/US0378331005, 422",
            "instrument/RU000A10DQA8, 503",
            "instrument/US5949181045, 404",
            "snapshot/currency?currency=US1, 400",
            "snapshot/currency?date=2026-02-31, 400",
            "snapshot/currency/not-a-uuid, 400",
            "snapshot/not-a-uuid, 400",
            "snapshot/00000000-0000-0000-0000-000000000001, 404",
            "snapshot/00000000-0000-0000-0000-000000000001/currency, 404",
            "snapshot/currency/00000000-0000-0000-0000-000000000001, 404"
    })
    void exposesStructuredErrors(String path, int status) throws Exception {
        JsonNode error = get(path, status);

        assertFalse(error.required("message").asText().isBlank());
        assertFalse(error.required("probableSolution").asText().isBlank());
    }

    @Test
    void partialCurrencySnapshotIsCompletedWithoutRewritingExistingRates() throws Exception {
        tasks.snapshotAllCurrencies();
        assertFalse(rates.isCurrentWindowComplete());
        JsonNode partial = get("snapshot/currency", 200);
        assertFalse(partial.isEmpty());

        tasks.completeSnapshotOfCurrentWindow();
        assertTrue(rates.isCurrentWindowComplete());
        JsonNode complete = get("snapshot/currency", 200);
        assertTrue(complete.size() >= partial.size());
        var currencies = new HashSet<String>();
        var ids = new HashSet<String>();
        for (JsonNode rate : complete) {
            assertTrue(currencies.add(rate.required("currency").asText()));
            ids.add(rate.required("id").asText());
        }
        for (JsonNode rate : partial) {
            assertTrue(ids.contains(rate.required("id").asText()));
        }

        JsonNode filtered = get("snapshot/currency?currency=%20cad%20", 200);
        assertEquals(1, filtered.size());
        JsonNode cad = filtered.get(0);
        assertEquals("CAD", cad.required("currency").asText());
        assertEquals(57.8763, cad.required("rateToRub").asDouble(), 1e-8);
        assertEquals(cad, get("snapshot/currency/" + cad.required("id").asText(), 200));
        assertEquals(cad.required("id").asText(), rates.getRateToRub("CAD").orElseThrow().getId().toString());
        assertTrue(get("snapshot/currency?date=2001-01-01", 200).isEmpty());

        tasks.completeSnapshotOfCurrentWindow();
        assertTrue(rates.snapshotAllCurrencies().isEmpty());
        assertEquals(complete, get("snapshot/currency", 200));
    }

    @Test
    void kafkaResultReferencesPersistedSnapshotAndRepeatedRequestReusesIt() throws Exception {
        JsonNode result = parse("RU000A1038V6");
        assertEquals("SUCCESS", result.required("status").asText());
        JsonNode snapshot = result.required("instrumentSnapshot");
        String id = snapshot.required("id").asText();
        JsonNode stored = get("snapshot/" + id, 200);

        assertEquals("RU000A1038V6", stored.required("isin").asText());
        assertEquals("SU26238RMFS4", stored.required("secId").asText());
        JsonNode bond = stored.required("instrumentDetails");
        assertEquals(49.825, bond.required("cleanPrice").asDouble(), 1e-9);
        assertEquals(2.53, bond.required("accruedInterest").asDouble(), 1e-9);
        assertEquals(1, bond.required("faceCurrency").required("rateToRub").asInt());
        assertEquals(snapshot.at("/instrumentDetails/cashFlows"), bond.required("cashFlows"));
        assertFalse(bond.required("cashFlows").isEmpty());
        assertTrue(get("snapshot/" + id + "/currency", 200).isEmpty());
        assertEquals(id, snapshots.getOrCreateSnapshot("  ru000a1038v6 ").id().toString());
        assertEquals(id, parse("RU000A1038V6").at("/instrumentSnapshot/id").asText());
        assertEquals("SU26238RMFS4", get("instrument/RU000A1038V6", 200).required("secId").asText());
    }

    @Test
    void unavailableMarketProducesCorrelatedFailureWithoutSavingSnapshot() throws Exception {
        JsonNode failure = parse("RU000A10DQA8");
        assertEquals("FAILED", failure.required("status").asText());
        assertFalse(failure.required("errorMessage").asText().isBlank());
        assertFalse(failure.hasNonNull("instrumentSnapshot"));
        assertTrue(snapshots.findSnapshotOfCurrentWindow("RU000A10DQA8").isEmpty());
    }

    private JsonNode parse(String isin) throws Exception {
        var request = new ParsingRequest(UUID.randomUUID(), UUID.randomUUID(), isin);
        var kafka = new KafkaTestClient(bootstrapServers, mapper);
        kafka.send("parsing.requests", request);
        JsonNode result = kafka.await("parsing.results", "hypotheticalTradeId", request.hypotheticalTradeId());
        assertEquals(request.scenarioId().toString(), result.required("scenarioId").asText());
        assertEquals(isin, result.required("isin").asText());
        return result;
    }

    private JsonNode get(String path, int expectedStatus) throws Exception {
        var request = HttpRequest.newBuilder(baseUri.resolve("api/v1/" + path))
                .timeout(Duration.ofSeconds(15)).GET().build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(expectedStatus, response.statusCode(), response.body());
        assertTrue(response.headers().firstValue("Content-Type").orElseThrow().contains("application/json"));
        return mapper.readTree(response.body());
    }
}
