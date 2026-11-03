package team.anonyms.stockcalculator.parsingservice.service;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import team.anonyms.stockcalculator.parsingservice.dto.InstrumentData;
import team.anonyms.stockcalculator.parsingservice.dto.kafka.ParsingResult;
import team.anonyms.stockcalculator.parsingservice.dto.kafka.instrumentdetails.BondDetailsDto;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.BondSnapshot;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.InstrumentSnapshot;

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
                            toBondDetailsDto((BondSnapshot) instrumentData.instrumentDetails())
                    )
            );
        }
    }

    private BondDetailsDto toBondDetailsDto(BondSnapshot bondSnapshot) {
        return new BondDetailsDto(
                bondSnapshot.getCouponType().toString(),
                bondSnapshot.getPaymentPeriod().toString(),
                bondSnapshot.getCouponIncomePerPeriod(),
                bondSnapshot.getAccruedCouponIncome(),
                bondSnapshot.getModifiedDuration(),
                bondSnapshot.getConvexity()
        );
    }
}
