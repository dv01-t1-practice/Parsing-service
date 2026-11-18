package team.anonyms.stockcalculator.parsingservice.service.client;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.MultivaluedMap;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.rest.client.ext.ClientHeadersFactory;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexAuthenticator;

/**
 * Adds the MOEX passport certificate to ISS requests if the service is authenticated. It only reads the cached
 * certificate: obtaining it is a blocking call, see {@link MoexAuthenticator#refreshIfNeeded()}.
 */
@RequiredArgsConstructor
@ApplicationScoped
public class MoexIssHeadersFactory implements ClientHeadersFactory {
    private final MoexAuthenticator moexAuthenticator;

    @Override
    public MultivaluedMap<String, String> update(
            MultivaluedMap<String, String> incomingHeaders,
            MultivaluedMap<String, String> clientOutgoingHeaders
    ) {
        MultivaluedMap<String, String> headers = new MultivaluedHashMap<>();
        moexAuthenticator.currentCertificate().ifPresent(
                certificate -> headers.add("Cookie", MoexAuthenticator.CERTIFICATE_COOKIE + "=" + certificate)
        );

        return headers;
    }
}
