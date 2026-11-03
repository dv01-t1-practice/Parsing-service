package team.anonyms.stockcalculator.parsingservice.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import team.anonyms.stockcalculator.parsingservice.dto.InstrumentData;
import team.anonyms.stockcalculator.parsingservice.dto.kafka.ParsingRequest;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.BondSnapshot;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.InstrumentDetails;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.InstrumentSnapshot;
import team.anonyms.stockcalculator.parsingservice.repository.CurrencyRepository;
import team.anonyms.stockcalculator.parsingservice.service.client.GitHubClient;

import java.util.stream.StreamSupport;

@Slf4j
@RequiredArgsConstructor
@ApplicationScoped
public class ParsingService {
    private final ObjectMapper objectMapper;
    private final CurrencyRepository currencyRepository;

    @Inject
    @RestClient
    GitHubClient gitHubClient;

    public InstrumentData parseMoex(ParsingRequest parsingRequest) {
        return null;
    }

    // TODO: refactor later
    public InstrumentData parseMockGithub(ParsingRequest parsingRequest) {
        String isin = parsingRequest.isin();
        String json = gitHubClient.getFile();

        try {
            JsonNode instrumentDataNode = StreamSupport.stream(objectMapper.readTree(json).spliterator(), false)
                    .filter((node) -> isin.equals(node.path("instrumentSnapshot").path("isin").asText()))
                    .findFirst()
                    .orElseThrow(() -> new EntityNotFoundException("Instrument is not found; isin=" + isin));

            ObjectNode instrumentSnapshotNode = (ObjectNode) instrumentDataNode.get("instrumentSnapshot");
            String currency = instrumentSnapshotNode.remove("currency").asText();

            InstrumentSnapshot instrumentSnapshot = objectMapper.treeToValue(
                    instrumentSnapshotNode, InstrumentSnapshot.class
            );

            instrumentSnapshot.setCurrency(
                    currencyRepository.findByName(currency).orElseThrow(
                            () -> new EntityNotFoundException("Currency is not found; currency=" + currency)
                    )
            );

            InstrumentDetails instrumentDetails = switch (instrumentSnapshot.getType()) {
                case BOND -> {
                    BondSnapshot bondSnapshot = objectMapper.treeToValue(
                            instrumentDataNode.get("instrumentDetails"), BondSnapshot.class);
                    bondSnapshot.setInstrumentSnapshot(instrumentSnapshot);

                    yield bondSnapshot;
                }
            };

            return new InstrumentData(
                    instrumentSnapshot,
                    instrumentDetails,
                    parsingRequest.scenarioId(),
                    parsingRequest.riskMetric()
            );
        } catch (JsonProcessingException e) {
            throw new RuntimeException("JSON cannot be parsed", e);
        }
    }
}