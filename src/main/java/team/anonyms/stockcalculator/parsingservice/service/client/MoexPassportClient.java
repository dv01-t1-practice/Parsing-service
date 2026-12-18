package team.anonyms.stockcalculator.parsingservice.service.client;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;
import org.jboss.resteasy.reactive.RestHeader;
import org.jboss.resteasy.reactive.RestResponse;

/**
 * Client of MOEX Passport. A successful authentication returns the passport certificate
 * in the body and in the {@code MicexPassportCert} cookie.
 */
@RegisterRestClient(configKey = "moex-passport")
public interface MoexPassportClient {
    @GET
    @Path("/authenticate")
    RestResponse<String> authenticate(@RestHeader("Authorization") String basicAuth);
}
