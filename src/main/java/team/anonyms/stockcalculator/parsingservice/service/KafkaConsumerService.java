package team.anonyms.stockcalculator.parsingservice.service;

import io.smallrye.reactive.messaging.annotations.Blocking;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import team.anonyms.stockcalculator.parsingservice.dto.kafka.ParsingRequest;
import team.anonyms.stockcalculator.parsingservice.dto.kafka.ParsingResult;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.InstrumentSnapshotDto;
import team.anonyms.stockcalculator.parsingservice.exception.ParsingException;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexIssRequests;
import team.anonyms.stockcalculator.parsingservice.validation.Isin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Slf4j
@RequiredArgsConstructor
@ApplicationScoped
public class KafkaConsumerService {
    private final SnapshotService snapshotService;
    private final KafkaProducerService kafkaProducerService;

    /**
     * Requests are taken in batches: those that have come within a second, e.g. for all trades of a calculated scenario
     * (see {@code parsing-requests} in application.yaml).
     * <ol>
     *     <li>Every instrument of a batch is handled once, even if several requests ask for it, and all of them get its
     *     result.</li>
     *     <li>Instruments with a snapshot of the current window are answered first: their data is in the database.</li>
     *     <li>The others are parsed one after another, and each is answered as soon as it is parsed. Their requests to
     *     MOEX wait in one queue and are repeated if they fail, see {@link MoexIssRequests}.</li>
     * </ol>
     * Every request is answered, even a failed one, so the risk service never waits for a result forever. Parsing makes
     * blocking HTTP and database calls, so it runs on a worker thread, one batch at a time.
     */
    @Incoming("parsing-requests")
    @Blocking
    public void consumeParsingRequests(List<ParsingRequest> parsingRequests) {
        long startedAt = System.nanoTime();
        Map<String, List<ParsingRequest>> requestsByCode = groupByInstrument(parsingRequests);
        if (requestsByCode.isEmpty()) {
            return;
        }

        log.atInfo()
                .setMessage("Parsing requests are received")
                .addKeyValue("instruments", requestsByCode.keySet())
                .addKeyValue("parsingRequests", parsingRequests)
                .log();

        Map<String, List<ParsingRequest>> toParse = new LinkedHashMap<>();
        requestsByCode.forEach((code, requests) -> findSnapshotOfCurrentWindow(code).ifPresentOrElse(
                snapshot -> requests.forEach(
                        request -> kafkaProducerService.sendParsingResult(ParsingResult.success(request, snapshot))
                ),
                () -> toParse.put(code, requests)
        ));

        int failed = 0;
        for (Map.Entry<String, List<ParsingRequest>> instrument : toParse.entrySet()) {
            List<ParsingResult> results = parse(instrument.getKey(), instrument.getValue());
            results.forEach(kafkaProducerService::sendParsingResult);

            if (results.getFirst().status() == ParsingResult.Status.FAILED) {
                failed++;
            }
        }

        log.atInfo()
                .setMessage("Parsing requests are answered")
                .addKeyValue("instruments", requestsByCode.size())
                .addKeyValue("reused", requestsByCode.size() - toParse.size())
                .addKeyValue("parsed", toParse.size() - failed)
                .addKeyValue("failed", failed)
                .addKeyValue("durationMs", (System.nanoTime() - startedAt) / 1_000_000)
                .log();
    }

    /**
     * Requests without an ISIN or with a wrong one, e.g. with a typo, are answered at once: MOEX is not asked
     *
     * @return requests by the code of their instrument, in the order the instruments come first
     */
    private Map<String, List<ParsingRequest>> groupByInstrument(List<ParsingRequest> parsingRequests) {
        Map<String, List<ParsingRequest>> requestsByCode = new LinkedHashMap<>();

        for (ParsingRequest parsingRequest : parsingRequests) {
            if (parsingRequest == null) {
                log.atWarn().setMessage("Empty or malformed parsing request is skipped").log();
            } else if (parsingRequest.isin() == null || parsingRequest.isin().isBlank()) {
                kafkaProducerService.sendParsingResult(ParsingResult.failure(parsingRequest, "ISIN is empty"));
            } else {
                String code = SnapshotService.normalizeCode(parsingRequest.isin());
                Optional<String> problem = Isin.findProblem(code);

                if (problem.isPresent()) {
                    kafkaProducerService.sendParsingResult(ParsingResult.failure(parsingRequest, problem.get()));
                } else {
                    requestsByCode.computeIfAbsent(code, ignored -> new ArrayList<>()).add(parsingRequest);
                }
            }
        }

        return requestsByCode;
    }

    /**
     * @return empty also if the database fails: the instrument is then parsed, and a repeated failure is answered
     */
    private Optional<InstrumentSnapshotDto> findSnapshotOfCurrentWindow(String code) {
        try {
            return snapshotService.findSnapshotOfCurrentWindow(code);
        } catch (RuntimeException e) {
            log.atWarn()
                    .setMessage("Snapshot of the current window cannot be looked up, the instrument is parsed")
                    .addKeyValue("isin", code)
                    .addKeyValue("error", e.getMessage())
                    .log();

            return Optional.empty();
        }
    }

    /**
     * @return results of the requests of the instrument, in their order
     */
    private List<ParsingResult> parse(String code, List<ParsingRequest> requests) {
        try {
            InstrumentSnapshotDto snapshot = snapshotService.getOrCreateSnapshot(code);

            return requests.stream().map(request -> ParsingResult.success(request, snapshot)).toList();
        } catch (ParsingException e) {
            log.atWarn()
                    .setMessage("Instrument cannot be parsed")
                    .addKeyValue("isin", code)
                    .addKeyValue("error", e.getMessage())
                    .log();

            return requests.stream().map(request -> ParsingResult.failure(request, e.getMessage())).toList();
        } catch (RuntimeException e) {
            log.atError()
                    .setMessage("Unexpected error while parsing an instrument")
                    .addKeyValue("isin", code)
                    .setCause(e)
                    .log();

            String error = "Unexpected error of the parsing service: " + e.getMessage();
            return requests.stream().map(request -> ParsingResult.failure(request, error)).toList();
        }
    }
}
