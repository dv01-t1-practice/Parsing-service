package team.anonyms.stockcalculator.parsingservice.service;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import team.anonyms.stockcalculator.parsingservice.dto.InstrumentData;
import team.anonyms.stockcalculator.parsingservice.dto.kafka.ParsingRequest;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.BondSnapshot;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.InstrumentSnapshot;
import team.anonyms.stockcalculator.parsingservice.repository.BondSnapshotRepository;
import team.anonyms.stockcalculator.parsingservice.repository.InstrumentSnapshotRepository;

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
    @Transactional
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
            InstrumentData instrumentData = parsingService.parseMockGithub(parsingRequest);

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
                    .setCause(e)
                    .log();
        }
    }
}
