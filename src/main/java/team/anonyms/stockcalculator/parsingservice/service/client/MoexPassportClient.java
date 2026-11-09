package team.anonyms.stockcalculator.parsingservice.service.client;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;

/**
 * Client of the Moscow Stock exchange
 */
@RegisterRestClient(configKey = "moex-passport")
public interface MoexPassportClient {
    @GET
    String authenticate(@HeaderParam("Authorization") String basicAuth);
}
