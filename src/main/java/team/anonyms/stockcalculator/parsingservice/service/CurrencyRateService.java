package team.anonyms.stockcalculator.parsingservice.service;

import com.fasterxml.jackson.databind.JsonNode;
import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import team.anonyms.stockcalculator.parsingservice.entity.CurrencySnapshot;
import team.anonyms.stockcalculator.parsingservice.exception.MarketDataUnavailableException;
import team.anonyms.stockcalculator.parsingservice.repository.CurrencySnapshotRepository;
import team.anonyms.stockcalculator.parsingservice.service.client.MoexIssClient;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexAuthenticator;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexCurrencyRateParser;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexIssRequests;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Provides snapshots of exchange rates to ruble. A recent snapshot is reused; otherwise the rate is parsed
 * from MOEX: the indicative rate first, then the currency market quote for currencies without an indicative rate.
 * <p>
 * Requests to MOEX are made outside transactions, so a slow response never holds a database connection.
 */
@Slf4j
@ApplicationScoped
public class CurrencyRateService {
    private final MoexIssClient moexIssClient;
    private final MoexIssRequests moexIssRequests;
    private final MoexAuthenticator moexAuthenticator;
    private final MoexCurrencyRateParser moexCurrencyRateParser;
    private final CurrencySnapshotRepository currencySnapshotRepository;
    private final Duration currencySnapshotTtl;

    public CurrencyRateService(
            @RestClient MoexIssClient moexIssClient,
            MoexIssRequests moexIssRequests,
            MoexAuthenticator moexAuthenticator,
            MoexCurrencyRateParser moexCurrencyRateParser,
            CurrencySnapshotRepository currencySnapshotRepository,
            @ConfigProperty(name = "parsing.currency-snapshot-ttl", defaultValue = "PT15M") Duration currencySnapshotTtl
    ) {
        this.moexIssClient = moexIssClient;
        this.moexIssRequests = moexIssRequests;
        this.moexAuthenticator = moexAuthenticator;
        this.moexCurrencyRateParser = moexCurrencyRateParser;
        this.currencySnapshotRepository = currencySnapshotRepository;
        this.currencySnapshotTtl = currencySnapshotTtl;
    }

    /**
     * @param currency ISO 4217 code
     * @return snapshot of the rate to ruble, or empty for ruble itself: its rate is always 1
     * @throws MarketDataUnavailableException if MOEX publishes no rate of the currency
     */
    public Optional<CurrencySnapshot> getRateToRub(String currency) {
        if (CurrencySnapshot.RUB.equals(currency)) {
            return Optional.empty();
        }

        Instant now = Instant.now();
        Optional<CurrencySnapshot> recent = QuarkusTransaction.requiringNew().call(
                () -> currencySnapshotRepository.findLatestFetchedAfter(currency, now.minus(currencySnapshotTtl))
        );
        if (recent.isPresent()) {
            return recent;
        }

        CurrencySnapshot parsed = parseRate(currency, now);

        return Optional.of(QuarkusTransaction.requiringNew().call(
                () -> currencySnapshotRepository
                        .findBySourceRate(parsed.getCurrency(), parsed.getSource(), parsed.getRelevantAt())
                        .orElseGet(() -> {
                            currencySnapshotRepository.persist(parsed);
                            log.atInfo()
                                    .setMessage("Currency snapshot is saved")
                                    .addKeyValue("currency", parsed.getCurrency())
                                    .addKeyValue("rateToRub", parsed.getRateToRub())
                                    .addKeyValue("source", parsed.getSource())
                                    .addKeyValue("relevantAt", parsed.getRelevantAt())
                                    .log();

                            return parsed;
                        })
        ));
    }

    private CurrencySnapshot parseRate(String currency, Instant fetchedAt) {
        moexAuthenticator.refreshIfNeeded();

        JsonNode indicativeRates = moexIssRequests.execute(
                "indicative rates",
                () -> moexIssClient.indicativeRates(MoexIssClient.INDICATIVE_RATES_BLOCKS)
        );
        Optional<CurrencySnapshot> indicativeRate = moexCurrencyRateParser.parseIndicativeRate(
                indicativeRates,
                currency,
                fetchedAt
        );
        if (indicativeRate.isPresent()) {
            return indicativeRate.get();
        }

        JsonNode currencyPair = moexIssRequests.execute(
                currency + "RUB_TOM quote",
                () -> moexIssClient.currencyPair(
                        currency + "RUB_TOM",
                        MoexIssClient.CURRENCY_BLOCKS,
                        MoexIssClient.CURRENCY_SECURITIES_COLUMNS,
                        MoexIssClient.CURRENCY_MARKETDATA_COLUMNS
                )
        );

        return moexCurrencyRateParser.parseCurrencyPairRate(currencyPair, currency, fetchedAt).orElseThrow(
                () -> new MarketDataUnavailableException("MOEX publishes no rate to ruble; currency=" + currency)
        );
    }
}
