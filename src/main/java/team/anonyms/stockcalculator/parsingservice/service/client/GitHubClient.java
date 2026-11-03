package team.anonyms.stockcalculator.parsingservice.service.client;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.rest.client.annotation.ClientHeaderParam;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;

@RegisterRestClient(configKey = "github")
@ClientHeaderParam(name = "User-Agent", value = "parsing-service")
public interface GitHubClient {
    @GET
    @Path("/kekishev/dv01-mock/main/test-data.json")
    @Produces(MediaType.TEXT_PLAIN)
    String getFile();
}