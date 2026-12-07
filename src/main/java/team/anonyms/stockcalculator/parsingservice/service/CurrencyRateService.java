package team.anonyms.stockcalculator.parsingservice.service;

import com.fasterxml.jackson.databind.JsonNode;
import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import team.anonyms.stockcalculator.parsingservice.entity.CurrencySnapshot;
import team.anonyms.stockcalculator.parsingservice.exception.MarketDataUnavailableException;
import team.anonyms.stockcalculator.parsingservice.repository.CurrencySnapshotRepository;
import team.anonyms.stockcalculator.parsingservice.service.client.MoexIssClient;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexAuthenticator;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexCurrencyRateParser;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexIssRequests;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Provides snapshots of exchange rates to ruble. Rates of all currencies are snapshotted when a day window starts,
 * see {@link SnapshotWindow}; a snapshot taken in the current window is reused. A currency without one is parsed from
 * MOEX when a calculation needs it: the indicative rate first, then the currency market quote for currencies without
 * an indicative rate.
 * <p>
 * Requests to MOEX are made outside transactions, so a slow response never holds a database connection. Parsing is
 * made under one lock, so the daily snapshot and a calculation never parse the same currency twice in a window.
 */
@Slf4j
@ApplicationScoped
public class CurrencyRateService {
    private final MoexIssClient moexIssClient;
    private final MoexIssRequests moexIssRequests;
    private final MoexAuthenticator moexAuthenticator;
    private final MoexCurrencyRateParser moexCurrencyRateParser;
    private final CurrencySnapshotRepository currencySnapshotRepository;
    private final SnapshotWindow snapshotWindow;
    private final ReentrantLock parsingLock = new ReentrantLock();

    public CurrencyRateService(
            @RestClient MoexIssClient moexIssClient,
            MoexIssRequests moexIssRequests,
            MoexAuthenticator moexAuthenticator,
            MoexCurrencyRateParser moexCurrencyRateParser,
            CurrencySnapshotRepository currencySnapshotRepository,
            SnapshotWindow snapshotWindow
    ) {
        this.moexIssClient = moexIssClient;
        this.moexIssRequests = moexIssRequests;
        this.moexAuthenticator = moexAuthenticator;
        this.moexCurrencyRateParser = moexCurrencyRateParser;
        this.currencySnapshotRepository = currencySnapshotRepository;
        this.snapshotWindow = snapshotWindow;
    }

    /**
     * @param currency ISO 4217 code
     * @return snapshot of the rate to ruble taken in the current window, or empty for ruble itself: its rate is
     * always 1
     * @throws MarketDataUnavailableException if MOEX publishes no rate of the currency
     */
    public Optional<CurrencySnapshot> getRateToRub(String currency) {
        if (CurrencySnapshot.RUB.equals(currency)) {
            return Optional.empty();
        }

        Optional<CurrencySnapshot> warm = findInCurrentWindow(currency);
        if (warm.isPresent()) {
            return warm;
        }

        parsingLock.lock();
        try {
            // The rate may have been parsed while the lock was awaited
            Optional<CurrencySnapshot> parsedMeanwhile = findInCurrentWindow(currency);
            if (parsedMeanwhile.isPresent()) {
                return parsedMeanwhile;
            }

            CurrencySnapshot parsed = parseRate(currency, Instant.now());
            save(List.of(parsed));

            return Optional.of(parsed);
        } finally {
            parsingLock.unlock();
        }
    }

    /**
     * Snapshots rates of all currencies MOEX publishes: indicative rates and quotes of {@code <CURRENCY>RUB_TOM}
     * pairs for currencies without an indicative rate. Currencies already snapshotted in the current window are
     * skipped, so a repeated call parses nothing new.
     *
     * @return snapshots taken by this call
     * @throws MarketDataUnavailableException if MOEX publishes no rates or does not respond
     */
    public List<CurrencySnapshot> snapshotAllCurrencies() {
        parsingLock.lock();
        try {
            Instant now = Instant.now();
            Set<String> snapshotted = QuarkusTransaction.requiringNew().call(
                    () -> currencySnapshotRepository.findCurrenciesFetchedAfter(snapshotWindow.startOf(now))
            );

            Map<String, CurrencySnapshot> rates = parseAllRates(now);
            rates.keySet().removeAll(snapshotted);
            List<CurrencySnapshot> parsed = List.copyOf(rates.values());
            save(parsed);

            log.atInfo()
                    .setMessage("Currencies are snapshotted")
                    .addKeyValue("window", snapshotWindow.dateOf(now))
                    .addKeyValue("snapshotted", rates.keySet())
                    .addKeyValue("skipped", snapshotted)
                    .log();

            return parsed;
        } finally {
            parsingLock.unlock();
        }
    }

    private Optional<CurrencySnapshot> findInCurrentWindow(String currency) {
        Instant windowStart = snapshotWindow.startOf(Instant.now());

        return QuarkusTransaction.requiringNew().call(
                () -> currencySnapshotRepository.findLatestFetchedAfter(currency, windowStart)
        );
    }

    private void save(Collection<CurrencySnapshot> currencySnapshots) {
        if (currencySnapshots.isEmpty()) {
            return;
        }

        QuarkusTransaction.requiringNew().run(() -> currencySnapshotRepository.persist(currencySnapshots));

        currencySnapshots.forEach(currencySnapshot -> log.atInfo()
                .setMessage("Currency snapshot is saved")
                .addKeyValue("currency", currencySnapshot.getCurrency())
                .addKeyValue("rateToRub", currencySnapshot.getRateToRub())
                .addKeyValue("source", currencySnapshot.getSource())
                .addKeyValue("relevantAt", currencySnapshot.getRelevantAt())
                .log());
    }

    private CurrencySnapshot parseRate(String currency, Instant fetchedAt) {
        moexAuthenticator.refreshIfNeeded();

        Optional<CurrencySnapshot> indicativeRate = moexCurrencyRateParser.parseIndicativeRate(
                requestIndicativeRates(),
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

    /**
     * Indicative rates are preferred: they are fixed by MOEX for the purpose. If one of the sources fails, the rates
     * of the other one are still taken.
     */
    private Map<String, CurrencySnapshot> parseAllRates(Instant fetchedAt) {
        moexAuthenticator.refreshIfNeeded();

        Map<String, CurrencySnapshot> rates = new TreeMap<>();
        MarketDataUnavailableException failure = null;

        try {
            rates.putAll(parseCurrencyBoard(fetchedAt));
        } catch (MarketDataUnavailableException e) {
            log.atWarn()
                    .setMessage("Rates of the currency market are not parsed, only indicative rates are taken")
                    .addKeyValue("error", e.getMessage())
                    .log();
            failure = e;
        }

        try {
            rates.putAll(moexCurrencyRateParser.parseIndicativeRates(requestIndicativeRates(), fetchedAt));
        } catch (MarketDataUnavailableException e) {
            log.atWarn()
                    .setMessage("Indicative rates are not parsed, only rates of the currency market are taken")
                    .addKeyValue("error", e.getMessage())
                    .log();
            failure = e;
        }

        if (rates.isEmpty()) {
            throw failure != null
                    ? failure
                    : new MarketDataUnavailableException("MOEX publishes no rates of currencies to ruble");
        }

        return rates;
    }

    /**
     * The board is requested block by block, so every response stays small
     */
    private Map<String, CurrencySnapshot> parseCurrencyBoard(Instant fetchedAt) {
        JsonNode securities = moexIssRequests.execute(
                "securities of the currency market",
                () -> moexIssClient.currencyBoard(
                        MoexIssClient.CURRENCY_BOARD_SECURITIES_BLOCKS,
                        MoexIssClient.CURRENCY_BOARD_SECURITIES_COLUMNS,
                        null
                )
        );
        JsonNode marketData = moexIssRequests.execute(
                "market data of the currency market",
                () -> moexIssClient.currencyBoard(
                        MoexIssClient.CURRENCY_BOARD_MARKETDATA_BLOCKS,
                        null,
                        MoexIssClient.CURRENCY_BOARD_MARKETDATA_COLUMNS
                )
        );

        return moexCurrencyRateParser.parseCurrencyPairRates(securities, marketData, fetchedAt);
    }

    private JsonNode requestIndicativeRates() {
        return moexIssRequests.execute(
                "indicative rates",
                () -> moexIssClient.indicativeRates(MoexIssClient.INDICATIVE_RATES_BLOCKS)
        );
    }
}
