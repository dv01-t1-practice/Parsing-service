package team.anonyms.stockcalculator.parsingservice.service;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import team.anonyms.stockcalculator.parsingservice.dto.kafka.ParsingResult;

@Slf4j
@ApplicationScoped
public class KafkaProducerService {
    @Inject
    @Channel("parsing-results")
    Emitter<ParsingResult> parsingResultEmitter;

    public void sendParsingResult(ParsingResult parsingResult) {
        parsingResultEmitter.send(parsingResult).whenComplete((ignored, error) -> {
            if (error != null) {
                log.atError()
                        .setMessage("Parsing result cannot be sent")
                        .addKeyValue("hypotheticalTradeId", parsingResult.hypotheticalTradeId())
                        .addKeyValue("isin", parsingResult.isin())
                        .setCause(error)
                        .log();
                return;
            }

            log.atInfo()
                    .setMessage("Parsing result is sent")
                    .addKeyValue("hypotheticalTradeId", parsingResult.hypotheticalTradeId())
                    .addKeyValue("isin", parsingResult.isin())
                    .addKeyValue("status", parsingResult.status())
                    .log();
        });
    }
}
