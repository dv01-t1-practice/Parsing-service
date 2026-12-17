package team.anonyms.stockcalculator.parsingservice.service;

import org.junit.jupiter.api.Test;
import team.anonyms.stockcalculator.parsingservice.dto.kafka.ParsingRequest;
import team.anonyms.stockcalculator.parsingservice.dto.kafka.ParsingResult;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.InstrumentSnapshotDto;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.InstrumentSnapshot;
import team.anonyms.stockcalculator.parsingservice.exception.MarketDataUnavailableException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class KafkaConsumerServiceTest {
    private static final UUID SCENARIO_ID = UUID.randomUUID();

    private final Map<String, InstrumentSnapshotDto> snapshotsOfWindow = new HashMap<>();
    private final Map<String, RuntimeException> failures = new HashMap<>();
    private final List<String> parsedCodes = new ArrayList<>();
    private final List<ParsingResult> results = new ArrayList<>();

    /**
     * Parses an instrument by saving a snapshot of the window for it, unless a failure is set for it
     */
    private final SnapshotService snapshotService = new SnapshotService(null, null, null, null, null, null, null) {
        @Override
        public Optional<InstrumentSnapshotDto> findSnapshotOfCurrentWindow(String isin) {
            return Optional.ofNullable(snapshotsOfWindow.get(normalizeCode(isin)));
        }

        @Override
        public InstrumentSnapshotDto getOrCreateSnapshot(String isin) {
            String code = normalizeCode(isin);
            if (snapshotsOfWindow.containsKey(code)) {
                return snapshotsOfWindow.get(code);
            }

            parsedCodes.add(code);
            if (failures.containsKey(code)) {
                throw failures.get(code);
            }

            InstrumentSnapshotDto snapshot = snapshot(code);
            snapshotsOfWindow.put(code, snapshot);
            return snapshot;
        }
    };

    private final KafkaConsumerService kafkaConsumerService = new KafkaConsumerService(
            snapshotService,
            new KafkaProducerService() {
                @Override
                public void sendParsingResult(ParsingResult parsingResult) {
                    results.add(parsingResult);
                }
            }
    );

    @Test
    void instrumentRequestedSeveralTimesIsParsedOnceAndEveryRequestIsAnswered() {
        ParsingRequest first = request("RU000A10DQB6");
        ParsingRequest sameInLowerCase = request(" ru000a10dqb6 ");
        ParsingRequest other = request("SU26238RMFS4");

        kafkaConsumerService.consumeParsingRequests(List.of(first, sameInLowerCase, other));

        assertEquals(List.of("RU000A10DQB6", "SU26238RMFS4"), parsedCodes);
        assertEquals(3, results.size());
        results.forEach(result -> assertEquals(ParsingResult.Status.SUCCESS, result.status()));

        // Every request gets its own trade and ISIN back, as it has sent them
        assertResultOf(first, results.get(0));
        assertResultOf(sameInLowerCase, results.get(1));
        assertResultOf(other, results.get(2));
        assertEquals(results.get(0).instrumentSnapshot(), results.get(1).instrumentSnapshot());
        assertEquals("SU26238RMFS4", results.get(2).instrumentSnapshot().isin());
    }

    @Test
    void instrumentsWithSnapshotOfWindowAreAnsweredBeforeParsing() {
        InstrumentSnapshotDto warmSnapshot = snapshot("SU26238RMFS4");
        snapshotsOfWindow.put("SU26238RMFS4", warmSnapshot);
        ParsingRequest cold = request("RU000A10DQB6");
        ParsingRequest warm = request("SU26238RMFS4");

        kafkaConsumerService.consumeParsingRequests(List.of(cold, warm));

        assertEquals(List.of("RU000A10DQB6"), parsedCodes);
        assertResultOf(warm, results.get(0));
        assertEquals(warmSnapshot, results.get(0).instrumentSnapshot());
        assertResultOf(cold, results.get(1));
    }

    @Test
    void failedInstrumentIsAnsweredAndOthersOfBatchAreParsed() {
        String error = "Request to MOEX ISS failed after 4 attempts: search; isin=RU000A10DQB6; error=no response in 8000 ms";
        failures.put("RU000A10DQB6", new MarketDataUnavailableException(error));
        ParsingRequest failed = request("RU000A10DQB6");
        ParsingRequest failedAgain = request("RU000A10DQB6");
        ParsingRequest parsed = request("SU26238RMFS4");

        kafkaConsumerService.consumeParsingRequests(List.of(failed, parsed, failedAgain));

        assertEquals(List.of("RU000A10DQB6", "SU26238RMFS4"), parsedCodes);
        assertEquals(3, results.size());
        for (ParsingResult result : List.of(results.get(0), results.get(1))) {
            assertEquals(ParsingResult.Status.FAILED, result.status());
            assertEquals(error, result.errorMessage());
            assertNull(result.instrumentSnapshot());
        }
        assertEquals(failed.hypotheticalTradeId(), results.get(0).hypotheticalTradeId());
        assertEquals(failedAgain.hypotheticalTradeId(), results.get(1).hypotheticalTradeId());
        assertResultOf(parsed, results.get(2));
        assertEquals(ParsingResult.Status.SUCCESS, results.get(2).status());
    }

    @Test
    void unexpectedErrorIsAnswered() {
        failures.put("RU000A10DQB6", new IllegalStateException("Connection pool is closed"));

        kafkaConsumerService.consumeParsingRequests(List.of(request("RU000A10DQB6")));

        assertEquals(ParsingResult.Status.FAILED, results.getFirst().status());
        assertEquals(
                "Unexpected error of the parsing service: Connection pool is closed",
                results.getFirst().errorMessage()
        );
    }

    @Test
    void requestWithoutIsinIsAnsweredAtOnceAndEmptyRecordIsSkipped() {
        ParsingRequest withoutIsin = request("  ");
        ParsingRequest valid = request("SU26238RMFS4");

        kafkaConsumerService.consumeParsingRequests(Arrays.asList(null, withoutIsin, valid));

        assertEquals(2, results.size());
        assertEquals(withoutIsin.hypotheticalTradeId(), results.get(0).hypotheticalTradeId());
        assertEquals(ParsingResult.Status.FAILED, results.get(0).status());
        assertEquals("ISIN is empty", results.get(0).errorMessage());
        assertResultOf(valid, results.get(1));
    }

    @Test
    void requestWithWrongIsinIsAnsweredWithoutParsing() {
        ParsingRequest withTypo = request("RU000A10DQB7");
        ParsingRequest tooShort = request("RU000A10DQB");
        ParsingRequest valid = request("RU000A10DQB6");

        kafkaConsumerService.consumeParsingRequests(List.of(withTypo, tooShort, valid));

        assertEquals(List.of("RU000A10DQB6"), parsedCodes);
        assertEquals(3, results.size());
        assertEquals(withTypo.hypotheticalTradeId(), results.get(0).hypotheticalTradeId());
        assertEquals(ParsingResult.Status.FAILED, results.get(0).status());
        assertTrue(results.get(0).errorMessage().startsWith("Check digit of the ISIN does not match"));
        assertEquals(
                "ISIN must have 12 characters, but has 11; isin=RU000A10DQB",
                results.get(1).errorMessage()
        );
        assertResultOf(valid, results.get(2));
        assertEquals(ParsingResult.Status.SUCCESS, results.get(2).status());
    }

    private static ParsingRequest request(String isin) {
        return new ParsingRequest(SCENARIO_ID, UUID.randomUUID(), isin);
    }

    private static InstrumentSnapshotDto snapshot(String code) {
        return new InstrumentSnapshotDto(
                UUID.randomUUID(),
                InstrumentSnapshot.InstrumentType.BOND,
                code,
                code,
                "TQOB",
                code,
                code,
                "MOEX",
                Instant.now(),
                null
        );
    }

    private static void assertResultOf(ParsingRequest request, ParsingResult result) {
        assertEquals(request.scenarioId(), result.scenarioId());
        assertEquals(request.hypotheticalTradeId(), result.hypotheticalTradeId());
        assertEquals(request.isin(), result.isin());
    }
}
