package team.anonyms.dv01.parsingservice.service;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import team.anonyms.dv01.parsingservice.dto.InstrumentData;
import team.anonyms.dv01.parsingservice.dto.kafka.ParsingResult;
import team.anonyms.dv01.parsingservice.entity.snapshot.InstrumentSnapshot;

@ApplicationScoped
public class KafkaProducerService {
    @Inject
    @Channel("parsing-results")
    private Emitter<ParsingResult> parsingRequestEmitter;

    public void sendParsingResult(InstrumentData instrumentData) {
        InstrumentSnapshot instrumentSnapshot = instrumentData.instrumentSnapshot();
        switch (instrumentSnapshot.getType()) {
            case BOND -> parsingRequestEmitter.send(
                    new ParsingResult(
                            instrumentData.scenarioId(),
                            instrumentData.riskMetric(),
                            instrumentSnapshot.getIsin(),
                            "BOND",
                            instrumentSnapshot.getName(),
                            instrumentSnapshot.getNominalPrice(),
                            instrumentSnapshot.getCleanPrice(),
                            instrumentData.instrumentDetails()
                    )
            );
        }
    }
}
