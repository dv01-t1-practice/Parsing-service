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
import team.anonyms.stockcalculator.parsingservice.service.client.MoexIssClient;
import team.anonyms.stockcalculator.parsingservice.service.client.MoexPassportClient;

import java.util.stream.StreamSupport;

@Slf4j
@RequiredArgsConstructor
@ApplicationScoped
public class ParsingService {
    private final ObjectMapper objectMapper;
    private final CurrencyRepository currencyRepository;

    @RestClient
    private final GitHubClient gitHubClient;
    @RestClient
    private final MoexIssClient moexIssClient;
    @RestClient
    private final MoexPassportClient moexPassportClient;

    public InstrumentData parseMoex(ParsingRequest parsingRequest) {
        return null;
    }
}