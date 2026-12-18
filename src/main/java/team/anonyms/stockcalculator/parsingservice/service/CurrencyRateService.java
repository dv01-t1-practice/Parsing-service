package team.anonyms.stockcalculator.parsingservice.service;

import com.fasterxml.jackson.databind.JsonNode;
import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import team.anonyms.stockcalculator.parsingservice.entity.CurrencySnapshot;
import team.anonyms.stockcalculator.parsingservice.exception.MarketDataUnavailableException;
import team.anonyms.stockcalculator.parsingservice.repository.CurrencySnapshotRepository;
import team.anonyms.stockcalculator.parsingservice.service.client.MoexIssClient;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexAuthenticator;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexCurrencyRateParser;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexCurrencyRateParser.Board;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexCurrencyRateParser.CurrencyPair;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexIssRequests;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

/**
 * Provides snapshots of exchange rates to ruble. The rates of all currencies are snapshotted at once, never one by
 * one: when a day window starts (see {@link SnapshotWindow}), at startup, and again while a source of MOEX has not
 * answered (see {@code CurrencySnapshotSchedulingTasks}). A calculation only reads the snapshot of its window; one that
 * comes before the snapshot is complete, e.g. right after 00:00, waits for it.
 * <p>
 * Rates are taken from these sources of MOEX, in the order of preference:
 * <ol>
 *     <li>indicative rates, which MOEX fixes for the purpose;</li>
 *     <li>the order book of the currency market (CETS): the TOM pair of a currency, or its TOD pair if TOM has no
 *     price;</li>
 *     <li>negotiated deals (CNGD), for currencies without a price in the order book.</li>
 * </ol>
 * Requests to MOEX are made outside transactions, so a slow response never holds a database connection.
 */
@Slf4j
@ApplicationScoped
public class CurrencyRateService {
    /**
     * Some networks freeze a connection to ISS after ~18 KB of a response, so prices of pairs are requested in parts:
     * prices of this many pairs take about 6 KB
     */
    private static final int PAIRS_PER_REQUEST = 40;
    private static final Duration SNAPSHOT_POLL_INTERVAL = Duration.ofMillis(500);

    private final MoexIssClient moexIssClient;
    private final MoexIssRequests moexIssRequests;
    private final MoexAuthenticator moexAuthenticator;
    private final MoexCurrencyRateParser moexCurrencyRateParser;
    private final CurrencySnapshotRepository currencySnapshotRepository;
    private final SnapshotWindow snapshotWindow;
    private final Duration snapshotWait;
    private final Duration snapshotPollInterval;
    private final ReentrantLock snapshotLock = new ReentrantLock();
    /**
     * The latest window whose snapshot every source of MOEX has answered for: a currency missing from it has no rate
     * on MOEX
     */
    private volatile LocalDate completeWindow;

    @Inject
    public CurrencyRateService(
            @RestClient MoexIssClient moexIssClient,
            MoexIssRequests moexIssRequests,
            MoexAuthenticator moexAuthenticator,
            MoexCurrencyRateParser moexCurrencyRateParser,
            CurrencySnapshotRepository currencySnapshotRepository,
            SnapshotWindow snapshotWindow,
            @ConfigProperty(name = "parsing.currency-snapshot-wait", defaultValue = "PT20S") Duration snapshotWait
    ) {
        this(
                moexIssClient,
                moexIssRequests,
                moexAuthenticator,
                moexCurrencyRateParser,
                currencySnapshotRepository,
                snapshotWindow,
                snapshotWait,
                SNAPSHOT_POLL_INTERVAL
        );
    }

    CurrencyRateService(
            MoexIssClient moexIssClient,
            MoexIssRequests moexIssRequests,
            MoexAuthenticator moexAuthenticator,
            MoexCurrencyRateParser moexCurrencyRateParser,
            CurrencySnapshotRepository currencySnapshotRepository,
            SnapshotWindow snapshotWindow,
            Duration snapshotWait,
            Duration snapshotPollInterval
    ) {
        this.moexIssClient = moexIssClient;
        this.moexIssRequests = moexIssRequests;
        this.moexAuthenticator = moexAuthenticator;
        this.moexCurrencyRateParser = moexCurrencyRateParser;
        this.currencySnapshotRepository = currencySnapshotRepository;
        this.snapshotWindow = snapshotWindow;
        this.snapshotWait = snapshotWait;
        this.snapshotPollInterval = snapshotPollInterval;
    }

    /**
     * @param currency ISO 4217 code
     * @return snapshot of the rate to ruble taken in the current window, or empty for ruble itself: its rate is
     * always 1
     * @throws MarketDataUnavailableException if MOEX publishes no rate of the currency, or the snapshot of the window
     * is not complete in {@code parsing.currency-snapshot-wait}
     */
    public Optional<CurrencySnapshot> getRateToRub(String currency) {
        if (CurrencySnapshot.RUB.equals(currency)) {
            return Optional.empty();
        }

        return Optional.of(awaitRate(currency, this::findInCurrentWindow));
    }

    /**
     * @return whether every source of MOEX has answered for the snapshot of the current window
     */
    public boolean isCurrentWindowComplete() {
        return snapshotWindow.dateOf(Instant.now()).equals(completeWindow);
    }

    /**
     * Snapshots the rates of all currencies MOEX publishes, unless the snapshot of the current window is complete
     * already. Currencies snapshotted in the window before are kept, so a repeated call only adds the rates that a
     * failed source has missed.
     *
     * @return snapshots taken by this call
     * @throws MarketDataUnavailableException if MOEX publishes no rates or does not respond
     */
    public List<CurrencySnapshot> snapshotAllCurrencies() {
        snapshotLock.lock();
        try {
            Instant now = Instant.now();
            LocalDate window = snapshotWindow.dateOf(now);
            if (window.equals(completeWindow)) {
                return List.of();
            }

            Set<String> snapshottedBefore = QuarkusTransaction.requiringNew().call(
                    () -> currencySnapshotRepository.findCurrenciesFetchedAfter(snapshotWindow.startOf(now))
            );

            ParsedRates parsed = parseAllRates(now);
            Map<String, CurrencySnapshot> rates = new TreeMap<>(parsed.rates());
            rates.keySet().removeAll(snapshottedBefore);
            List<CurrencySnapshot> snapshots = List.copyOf(rates.values());
            save(snapshots);

            // Marked after saving: a calculation that sees the window complete finds its rates saved
            if (parsed.complete()) {
                markComplete(window);
            }

            log.atInfo()
                    .setMessage(parsed.complete()
                            ? "Currencies are snapshotted"
                            : "Currencies are snapshotted partly, the snapshot is repeated")
                    .addKeyValue("window", window)
                    .addKeyValue("snapshotted", rates.keySet())
                    .addKeyValue("snapshottedBefore", snapshottedBefore)
                    .addKeyValue("withoutRateOnMoex", parsed.withoutRate())
                    .log();

            return snapshots;
        } finally {
            snapshotLock.unlock();
        }
    }

    /**
     * Takes the rate from the snapshot of the current window. If the window is not complete, waits for its snapshot
     * up to {@code parsing.currency-snapshot-wait}.
     *
     * @param findInCurrentWindow finds the rate of a currency in the snapshot of the current window
     */
    CurrencySnapshot awaitRate(String currency, Function<String, Optional<CurrencySnapshot>> findInCurrentWindow) {
        long deadline = System.nanoTime() + snapshotWait.toNanos();
        boolean waited = false;

        while (true) {
            // Read before the rate: a complete window has all of its rates saved
            boolean complete = isCurrentWindowComplete();
            Optional<CurrencySnapshot> rate = findInCurrentWindow.apply(currency);
            if (rate.isPresent()) {
                if (waited) {
                    log.atInfo()
                            .setMessage("Rate is taken from the snapshot of the window it has waited for")
                            .addKeyValue("currency", currency)
                            .log();
                }

                return rate.get();
            }

            if (complete) {
                throw new MarketDataUnavailableException("MOEX publishes no rate to ruble; currency=" + currency);
            }

            if (System.nanoTime() - deadline >= 0) {
                throw new MarketDataUnavailableException(
                        "Rates of currencies are not snapshotted yet in the window of the day; window="
                                + snapshotWindow.dateOf(Instant.now()) + "; currency=" + currency
                );
            }

            if (!waited) {
                log.atInfo()
                        .setMessage("Rate waits for the snapshot of the window")
                        .addKeyValue("currency", currency)
                        .log();
                waited = true;
            }

            try {
                Thread.sleep(snapshotPollInterval);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new MarketDataUnavailableException("Waiting for the rate is interrupted; currency=" + currency, e);
            }
        }
    }

    /**
     * Marks the snapshot of the window complete: every source of MOEX has answered
     */
    void markComplete(LocalDate window) {
        completeWindow = window;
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

    /**
     * Requests the sources in the order of preference: each one is asked only for the currencies that no former source
     * has a rate of. If a source fails, the rates of the others are still taken, and the snapshot is not complete.
     */
    private ParsedRates parseAllRates(Instant fetchedAt) {
        moexAuthenticator.refreshIfNeeded();

        Map<String, CurrencySnapshot> rates = new TreeMap<>();
        List<MarketDataUnavailableException> failures = new ArrayList<>();

        try {
            rates.putAll(moexCurrencyRateParser.parseIndicativeRates(requestIndicativeRates(), fetchedAt));
        } catch (MarketDataUnavailableException e) {
            failures.add(sourceFailure("indicative rates", e));
        }

        List<CurrencyPair> pairs = List.of();
        try {
            pairs = requestCurrencyPairs();
            rates.putAll(requestPairRates(
                    Board.ORDER_BOOK,
                    MoexIssClient.CURRENCY_ORDER_BOOK,
                    pairsWithoutRate(pairs, rates),
                    fetchedAt
            ));
        } catch (MarketDataUnavailableException e) {
            failures.add(sourceFailure("order book of the currency market", e));
        }

        try {
            rates.putAll(requestPairRates(
                    Board.NEGOTIATED_DEALS,
                    MoexIssClient.CURRENCY_NEGOTIATED_DEALS,
                    pairsWithoutRate(pairs, rates),
                    fetchedAt
            ));
        } catch (MarketDataUnavailableException e) {
            failures.add(sourceFailure("negotiated deals of the currency market", e));
        }

        if (rates.isEmpty()) {
            throw failures.isEmpty()
                    ? new MarketDataUnavailableException("MOEX publishes no rates of currencies to ruble")
                    : failures.getFirst();
        }

        Set<String> withoutRate = new TreeSet<>();
        pairs.forEach(pair -> withoutRate.add(pair.currency()));
        withoutRate.removeAll(rates.keySet());
        return new ParsedRates(rates, failures.isEmpty(), withoutRate);
    }

    private static List<CurrencyPair> pairsWithoutRate(List<CurrencyPair> pairs, Map<String, CurrencySnapshot> rates) {
        return pairs.stream()
                .filter(pair -> !rates.containsKey(pair.currency()))
                .toList();
    }

    private static MarketDataUnavailableException sourceFailure(String source, MarketDataUnavailableException e) {
        log.atWarn()
                .setMessage("Source of rates has not answered, the rates of other sources are taken")
                .addKeyValue("source", source)
                .addKeyValue("error", e.getMessage())
                .log();

        return e;
    }

    private List<CurrencyPair> requestCurrencyPairs() {
        JsonNode response = moexIssRequests.execute(
                "currency pairs of the currency market",
                () -> moexIssClient.currencyBoard(
                        MoexIssClient.CURRENCY_ORDER_BOOK,
                        null,
                        MoexIssClient.CURRENCY_PAIRS_BLOCKS,
                        MoexIssClient.CURRENCY_PAIRS_COLUMNS,
                        null
                )
        );

        return moexCurrencyRateParser.parseCurrencyPairs(response);
    }

    private Map<String, CurrencySnapshot> requestPairRates(
            Board board,
            String boardId,
            List<CurrencyPair> pairs,
            Instant fetchedAt
    ) {
        List<JsonNode> responses = new ArrayList<>();
        for (int from = 0; from < pairs.size(); from += PAIRS_PER_REQUEST) {
            String secIds = String.join(",", pairs.subList(from, Math.min(from + PAIRS_PER_REQUEST, pairs.size()))
                    .stream()
                    .map(CurrencyPair::secId)
                    .toList());

            responses.add(moexIssRequests.execute(
                    "prices of currency pairs; board=" + boardId + "; securities=" + secIds,
                    () -> moexIssClient.currencyBoard(
                            boardId,
                            secIds,
                            MoexIssClient.CURRENCY_RATES_BLOCKS,
                            MoexIssClient.CURRENCY_RATES_SECURITIES_COLUMNS,
                            MoexIssClient.CURRENCY_RATES_MARKETDATA_COLUMNS
                    )
            ));
        }

        return moexCurrencyRateParser.parseCurrencyPairRates(board, responses, fetchedAt);
    }

    private JsonNode requestIndicativeRates() {
        return moexIssRequests.execute(
                "indicative rates",
                () -> moexIssClient.indicativeRates(MoexIssClient.INDICATIVE_RATES_BLOCKS)
        );
    }

    /**
     * @param complete whether every source has answered
     * @param withoutRate currencies of pairs of the currency market that no source has a price of
     */
    private record ParsedRates(Map<String, CurrencySnapshot> rates, boolean complete, Set<String> withoutRate) {
    }
}
