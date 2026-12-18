package team.anonyms.stockcalculator.parsingservice.service.moex;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.core.NewCookie;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.jboss.resteasy.reactive.RestResponse;
import team.anonyms.stockcalculator.parsingservice.service.client.MoexPassportClient;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

/**
 * Obtains and caches the MOEX passport certificate.
 * <p>
 * Authentication is optional: ISS serves the same data to anonymous clients with a 15-minute delay.
 * Real-time data requires a paid MOEX subscription bound to the account. If credentials are not configured
 * or authentication fails, ISS is used anonymously.
 */
@Slf4j
@ApplicationScoped
public class MoexAuthenticator {
    public static final String CERTIFICATE_COOKIE = "MicexPassportCert";

    private static final String CERTIFICATE_HEADER = "X-Moex-Passport-Certificate";
    private static final Duration RETRY_AFTER_FAILURE = Duration.ofMinutes(5);

    private final MoexPassportClient moexPassportClient;
    private final String basicAuthorization;
    private final Duration certificateTtl;

    private volatile Certificate certificate;
    private volatile Instant nextAttemptAt = Instant.EPOCH;

    private record Certificate(String value, Instant expiresAt) {
    }

    public MoexAuthenticator(
            @RestClient MoexPassportClient moexPassportClient,
            @ConfigProperty(name = "moex.username") Optional<String> username,
            @ConfigProperty(name = "moex.password") Optional<String> password,
            @ConfigProperty(name = "moex.passport.certificate-ttl", defaultValue = "PT1H") Duration certificateTtl
    ) {
        this.moexPassportClient = moexPassportClient;
        this.certificateTtl = certificateTtl;
        this.basicAuthorization = username.isPresent() && password.isPresent()
                ? "Basic " + Base64.getEncoder().encodeToString(
                        (username.get() + ":" + password.get()).getBytes(StandardCharsets.UTF_8)
                )
                : null;
    }

    public boolean isEnabled() {
        return basicAuthorization != null;
    }

    /**
     * Authenticates if credentials are configured and there is no valid certificate. Never throws.
     * It is a blocking call, so it must not be invoked from an I/O thread.
     */
    public synchronized void refreshIfNeeded() {
        Instant now = Instant.now();
        if (!isEnabled() || currentCertificate().isPresent() || now.isBefore(nextAttemptAt)) {
            return;
        }

        try {
            RestResponse<String> response = moexPassportClient.authenticate(basicAuthorization);
            String value = extractCertificate(response).orElseThrow(
                    () -> new IllegalStateException("MOEX passport response has no certificate")
            );

            certificate = new Certificate(value, now.plus(certificateTtl));
            log.atInfo()
                    .setMessage("MOEX passport certificate is obtained")
                    .addKeyValue("expiresAt", certificate.expiresAt())
                    .log();
        } catch (RuntimeException e) {
            certificate = null;
            nextAttemptAt = now.plus(RETRY_AFTER_FAILURE);
            log.atWarn()
                    .setMessage("MOEX passport authentication failed, ISS is used anonymously (delayed data)")
                    .addKeyValue("error", e.getMessage())
                    .addKeyValue("nextAttemptAt", nextAttemptAt)
                    .log();
        }
    }

    /**
     * @return the cached certificate if it has not expired. Never makes requests.
     */
    public Optional<String> currentCertificate() {
        Certificate cached = certificate;
        return cached != null && cached.expiresAt().isAfter(Instant.now())
                ? Optional.of(cached.value())
                : Optional.empty();
    }

    private static Optional<String> extractCertificate(RestResponse<String> response) {
        NewCookie cookie = response.getCookies().get(CERTIFICATE_COOKIE);
        if (cookie != null && isPresent(cookie.getValue())) {
            return Optional.of(cookie.getValue());
        }

        String header = response.getHeaderString(CERTIFICATE_HEADER);
        if (isPresent(header)) {
            return Optional.of(header.trim());
        }

        String body = response.getEntity();
        return isPresent(body) ? Optional.of(body.trim()) : Optional.empty();
    }

    private static boolean isPresent(String value) {
        return value != null && !value.isBlank();
    }
}
