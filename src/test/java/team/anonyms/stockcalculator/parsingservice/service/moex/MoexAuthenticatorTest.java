package team.anonyms.stockcalculator.parsingservice.service.moex;

import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.NewCookie;
import org.jboss.resteasy.reactive.RestResponse;
import org.junit.jupiter.api.Test;
import team.anonyms.stockcalculator.parsingservice.service.client.MoexIssHeadersFactory;
import team.anonyms.stockcalculator.parsingservice.service.client.MoexPassportClient;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class MoexAuthenticatorTest {
    private static final Duration TTL = Duration.ofHours(1);

    @Test
    void incompleteCredentialsDoNotTriggerPassportRequestsOrForwardClientCookies() {
        MoexAuthenticator auth = new MoexAuthenticator(
                header -> fail("Unexpected authentication"), Optional.of("user"), Optional.empty(), TTL
        );
        auth.refreshIfNeeded();
        assertFalse(auth.isEnabled());
        var incoming = new MultivaluedHashMap<String, String>();
        incoming.add("Cookie", "session=private");
        assertTrue(new MoexIssHeadersFactory(auth).update(incoming, new MultivaluedHashMap<>()).isEmpty());
    }

    @Test
    void prefersCookieAndReusesItUntilExpiry() {
        AtomicInteger calls = new AtomicInteger();
        MoexAuthenticator auth = authenticator(header -> {
            assertEquals("Basic dXNlcjpwYXNz", header);
            calls.incrementAndGet();
            return RestResponse.ResponseBuilder.ok("body")
                    .header("X-Moex-Passport-Certificate", "header")
                    .cookie(new NewCookie.Builder("MicexPassportCert").value("ticket").build())
                    .build();
        }, TTL);
        auth.refreshIfNeeded();
        auth.refreshIfNeeded();

        assertEquals(1, calls.get());
        assertEquals("MicexPassportCert=ticket", new MoexIssHeadersFactory(auth)
                .update(new MultivaluedHashMap<>(), new MultivaluedHashMap<>()).getFirst("Cookie"));
    }

    @Test
    void fallsBackToTrimmedHeaderThenResponseBody() {
        MoexAuthenticator header = authenticator(ignored -> RestResponse.ResponseBuilder.ok("body")
                .header("X-Moex-Passport-Certificate", " header ").build(), TTL);
        MoexAuthenticator body = authenticator(ignored -> RestResponse.ok(" body "), TTL);

        header.refreshIfNeeded();
        body.refreshIfNeeded();

        assertEquals(Optional.of("header"), header.currentCertificate());
        assertEquals(Optional.of("body"), body.currentCertificate());
    }

    @Test
    void expiredCertificateIsNeverSentAndCanBeRefreshed() {
        AtomicInteger calls = new AtomicInteger();
        MoexAuthenticator auth = authenticator(ignored -> RestResponse.ok("ticket" + calls.incrementAndGet()), Duration.ZERO);
        auth.refreshIfNeeded();
        assertTrue(auth.currentCertificate().isEmpty());
        auth.refreshIfNeeded();
        assertEquals(2, calls.get());
    }

    @Test
    void emptyCertificateFallsBackToAnonymousAccessWithoutRetryStorm() {
        AtomicInteger calls = new AtomicInteger();
        MoexAuthenticator auth = authenticator(ignored -> {
            calls.incrementAndGet();
            return RestResponse.ok(" ");
        }, TTL);
        auth.refreshIfNeeded();
        auth.refreshIfNeeded();
        assertEquals(1, calls.get());
        assertTrue(auth.currentCertificate().isEmpty());
    }

    private static MoexAuthenticator authenticator(MoexPassportClient client, Duration ttl) {
        return new MoexAuthenticator(client, Optional.of("user"), Optional.of("pass"), ttl);
    }
}
