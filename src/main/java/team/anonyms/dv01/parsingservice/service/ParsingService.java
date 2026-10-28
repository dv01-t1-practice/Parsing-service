package team.anonyms.dv01.parsingservice.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.json.JsonMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import team.anonyms.dv01.parsingservice.dto.InstrumentData;
import team.anonyms.dv01.parsingservice.service.client.GitHubClient;

import java.util.*;

@Slf4j
@RequiredArgsConstructor
@ApplicationScoped
public class ParsingService {
    private final JsonMapper jsonMapper;

    @Inject
    @RestClient
    GitHubClient gitHubClient;

    public InstrumentData parse(String isin) {
        String json = gitHubClient.getFile();

        try {
            List<InstrumentData> instrumentDataList = jsonMapper.readValue(json, new TypeReference<>() {});

            return instrumentDataList.stream().filter(
                    (instrumentData) -> instrumentData.instrumentSnapshot().getIsin().equals(isin)).findFirst()
                    .orElseThrow(() -> new EntityNotFoundException("Instrument is not found; isin=" + isin));
        } catch (JsonProcessingException e) {
            throw new RuntimeException("JSON cannot be parsed", e);
        }
    }
}