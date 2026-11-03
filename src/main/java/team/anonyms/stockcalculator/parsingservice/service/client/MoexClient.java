package team.anonyms.stockcalculator.parsingservice.service.client;

import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;

/**
 * Client of the Moscow Stock exchange
 */
@RegisterRestClient(configKey = "moex")
public interface MoexClient {
}
