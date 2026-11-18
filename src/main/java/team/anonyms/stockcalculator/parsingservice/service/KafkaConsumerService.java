package team.anonyms.stockcalculator.parsingservice.service;

import io.smallrye.reactive.messaging.annotations.Blocking;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import team.anonyms.stockcalculator.parsingservice.dto.kafka.ParsingRequest;
import team.anonyms.stockcalculator.parsingservice.dto.kafka.ParsingResult;
import team.anonyms.stockcalculator.parsingservice.exception.ParsingException;

@Slf4j
@RequiredArgsConstructor
@ApplicationScoped
public class KafkaConsumerService {
    private final SnapshotService snapshotService;
    private final KafkaProducerService kafkaProducerService;

    /**
     * Every request is answered, even a failed one, so the risk service never waits for a result forever.
     * Parsing makes blocking HTTP and database calls, so it runs on a worker thread.
     */
    @Incoming("parsing-requests")
    @Blocking
    public void consumeParsingRequest(ParsingRequest parsingRequest) {
        if (parsingRequest == null) {
            log.atWarn().setMessage("Empty or malformed parsing request is skipped").log();
            return;
        }

        log.atInfo()
                .setMessage("Request for parsing is received")
                .addKeyValue("parsingRequest", parsingRequest)
                .log();

        kafkaProducerService.sendParsingResult(parse(parsingRequest));
    }

    private ParsingResult parse(ParsingRequest parsingRequest) {
        if (parsingRequest.isin() == null || parsingRequest.isin().isBlank()) {
            return ParsingResult.failure(parsingRequest, "ISIN is empty");
        }

        try {
            return ParsingResult.success(parsingRequest, snapshotService.getOrCreateSnapshot(parsingRequest.isin()));
        } catch (ParsingException e) {
            log.atWarn()
                    .setMessage("Instrument cannot be parsed")
                    .addKeyValue("isin", parsingRequest.isin())
                    .addKeyValue("error", e.getMessage())
                    .log();

            return ParsingResult.failure(parsingRequest, e.getMessage());
        } catch (RuntimeException e) {
            log.atError()
                    .setMessage("Unexpected error while parsing an instrument")
                    .addKeyValue("isin", parsingRequest.isin())
                    .setCause(e)
                    .log();

            return ParsingResult.failure(parsingRequest, "Unexpected error of the parsing service: " + e.getMessage());
        }
    }
}
