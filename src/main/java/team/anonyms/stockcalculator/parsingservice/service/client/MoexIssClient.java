package team.anonyms.stockcalculator.parsingservice.service.client;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;
import org.jboss.resteasy.reactive.RestPath;
import org.jboss.resteasy.reactive.RestQuery;

import java.util.UUID;

@RegisterRestClient(configKey = "moex-iss")
public interface MoexIssClient {
    @GET
    @Path("/iss/securities/{securityId}.json")
    String security(@RestPath("securityId") UUID securityId);

    @GET
    @Path("/iss/engines/stock/markets/bonds/boards/TQOB/securities/{securityId}.json")
    String bondQuote(@RestPath("securityId") UUID securityId, @RestQuery("iss.meta") String meta);
}
