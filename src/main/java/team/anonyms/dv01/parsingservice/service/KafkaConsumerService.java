package team.anonyms.dv01.parsingservice.service;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import team.anonyms.dv01.parsingservice.dto.InstrumentData;
import team.anonyms.dv01.parsingservice.dto.kafka.ParsingRequest;
import team.anonyms.dv01.parsingservice.entity.snapshot.BondSnapshot;
import team.anonyms.dv01.parsingservice.entity.snapshot.InstrumentSnapshot;
import team.anonyms.dv01.parsingservice.repository.BondSnapshotRepository;
import team.anonyms.dv01.parsingservice.repository.InstrumentSnapshotRepository;

import java.util.Optional;

@Slf4j
@RequiredArgsConstructor
@ApplicationScoped
public class KafkaConsumerService {
    private final ParsingService parsingService;
    private final KafkaProducerService kafkaProducerService;
    private final InstrumentSnapshotRepository instrumentSnapshotRepository;
    private final BondSnapshotRepository bondSnapshotRepository;

    // TODO: improve error handling
    @Incoming("parsing-requests")
    public void consumeParsingResult(ParsingRequest parsingRequest) {
        log.atInfo()
                .setMessage("Request for parsing is received")
                .addKeyValue("parsingRequest", parsingRequest)
                .log();

        Optional<InstrumentSnapshot> instrumentSnapshotOptional = instrumentSnapshotRepository
                .findByIsinOptional(parsingRequest.isin());

        if (instrumentSnapshotOptional.isPresent()) {
            kafkaProducerService.sendParsingResult(
                    new InstrumentData(
                            instrumentSnapshotOptional.get(),
                            bondSnapshotRepository.findById(instrumentSnapshotOptional.get().getId()), // TODO: fix in the future!!!
                            parsingRequest.scenarioId(),
                            parsingRequest.riskMetric()
                    )
            );

            return;
        }

        try {
            InstrumentData instrumentData = parsingService.parse(parsingRequest);

            switch (instrumentData.instrumentSnapshot().getType()) {
                case BOND ->  {
                    instrumentSnapshotRepository.persist(instrumentData.instrumentSnapshot());
                    bondSnapshotRepository.persist((BondSnapshot) instrumentData.instrumentDetails());

                    kafkaProducerService.sendParsingResult(instrumentData);
                }
            }

        } catch (RuntimeException e) {
            log.atError()
                    .setMessage(e.getMessage())
                    .setCause(e.getCause())
                    .log();
        }
    }
}
