package team.anonyms.stockcalculator.parsingservice.service.moex;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.enterprise.context.ApplicationScoped;
import team.anonyms.stockcalculator.parsingservice.entity.CurrencySnapshot;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.BinaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Converts MOEX ISS responses with exchange rates into currency snapshots (not persisted yet)
 */
@ApplicationScoped
public class MoexCurrencyRateParser {
    private static final String INDICATIVE_RATE_SUFFIX = "/RUB";
    /**
     * Short name of a pair that exchanges a currency for rubles, e.g. {@code USDRUB_TOM} of {@code USD000UTSTOM} or
     * {@code UAHRUB_TOD} of {@code UAH000000TOM}: codes of securities do not follow one pattern, short names do. Swaps
     * are named otherwise ({@code USD_TODTOM}, {@code USDRUB_TOM1W}): their prices are differences of two rates.
     */
    private static final Pattern CURRENCY_PAIR = Pattern.compile("([A-Z]{3})RUB_(TOM|TOD)");

    /**
     * Board of the MOEX currency market a price is taken from
     */
    public enum Board {
        /**
         * The order book (CETS)
         */
        ORDER_BOOK,
        /**
         * Negotiated deals (CNGD): prices of single deals of two parties, which may be far from the market. They are
         * taken only for currencies without a price in the order book.
         */
        NEGOTIATED_DEALS
    }

    /**
     * Settlement of a pair, in the order of preference: tomorrow, the main settlement of the market, then today
     */
    public enum Settlement {
        TOM,
        TOD
    }

    /**
     * A pair of the currency market that exchanges a currency for rubles
     *
     * @param secId code of the security on MOEX, e.g. {@code USD000UTSTOM}
     * @param currency ISO 4217 code
     */
    public record CurrencyPair(String secId, String currency, Settlement settlement) {
    }

    /**
     * @return the latest indicative rate of every currency MOEX publishes it for, by currency
     */
    public Map<String, CurrencySnapshot> parseIndicativeRates(JsonNode response, Instant fetchedAt) {
        Map<String, CurrencySnapshot> rates = new TreeMap<>();

        for (IssTable.Row row : IssTable.of(response, "securities").rows()) {
            String currency = currencyOfIndicativeRate(row.string("secid"));
            if (currency == null || !isPositive(row.decimal("rate")) || row.date("tradedate") == null) {
                continue;
            }

            CurrencySnapshot rate = CurrencySnapshot.builder()
                    .currency(currency)
                    .rateToRub(row.decimal("rate"))
                    .source(CurrencySnapshot.Source.MOEX_INDICATIVE_RATE)
                    .relevantAt(relevantAt(row))
                    .fetchedAt(fetchedAt)
                    .build();

            // Rates of the intermediate and the main clearings are both listed: the latest one is taken
            rates.merge(currency, rate, BinaryOperator.maxBy(Comparator.comparing(CurrencySnapshot::getRelevantAt)));
        }

        return rates;
    }

    /**
     * Pairs of a board of the currency market that exchange a currency for rubles. Precious metals are traded on the
     * board too, but they are not currencies: e.g. GLD is not an ISO 4217 code, so they are skipped.
     *
     * @param response the {@code securities} block with {@code SECID}, {@code SHORTNAME}, {@code FACEUNIT} and
     * {@code CURRENCYID}
     */
    public List<CurrencyPair> parseCurrencyPairs(JsonNode response) {
        List<CurrencyPair> pairs = new ArrayList<>();
        for (IssTable.Row row : IssTable.of(response, "securities").rows()) {
            currencyPairOf(row).ifPresent(pairs::add);
        }

        return pairs;
    }

    /**
     * Takes the rate of every currency with a price on the board: of its TOM pair, or of its TOD pair if TOM has no
     * price. A price is today's weighted average price, or the price of the previous trading day if there are no
     * trades today. Pairs are quoted for {@code FACEVALUE} units of the currency, e.g. 100 KZT, so the price is
     * divided by it.
     *
     * @param responses the {@code securities} and {@code marketdata} blocks of pairs of the board; the pairs of a board
     * may be requested in parts
     * @return rates by currency
     */
    public Map<String, CurrencySnapshot> parseCurrencyPairRates(
            Board board,
            Collection<JsonNode> responses,
            Instant fetchedAt
    ) {
        Map<String, IssTable.Row> marketDataBySecId = new HashMap<>();
        for (JsonNode response : responses) {
            for (IssTable.Row row : IssTable.of(response, "marketdata").rows()) {
                if (row.string("SECID") != null) {
                    marketDataBySecId.putIfAbsent(row.string("SECID"), row);
                }
            }
        }

        Map<String, PricedPair> bestPairs = new TreeMap<>();
        for (JsonNode response : responses) {
            IssTable securitiesTable = IssTable.of(response, "securities");
            for (IssTable.Row securities : securitiesTable.rows()) {
                Optional<CurrencyPair> pair = currencyPairOf(securities);
                if (pair.isEmpty()) {
                    continue;
                }

                IssTable.Row marketData = Objects.requireNonNullElseGet(
                        marketDataBySecId.get(pair.get().secId()),
                        securitiesTable::emptyRow
                );
                rateOf(board, pair.get(), securities, marketData, fetchedAt).ifPresent(rate -> bestPairs.merge(
                        pair.get().currency(),
                        new PricedPair(pair.get(), rate),
                        BinaryOperator.minBy(Comparator.comparing(priced -> priced.pair().settlement()))
                ));
            }
        }

        Map<String, CurrencySnapshot> rates = new TreeMap<>();
        bestPairs.forEach((currency, priced) -> rates.put(currency, priced.rate()));
        return rates;
    }

    private static Optional<CurrencyPair> currencyPairOf(IssTable.Row row) {
        String shortName = row.string("SHORTNAME");
        if (shortName == null) {
            return Optional.empty();
        }

        Matcher matcher = CURRENCY_PAIR.matcher(shortName.toUpperCase(Locale.ROOT));
        if (!matcher.matches()) {
            return Optional.empty();
        }

        String currency = matcher.group(1);
        if (!currency.equals(row.string("FACEUNIT"))
                || !CurrencySnapshot.RUB.equals(row.string("CURRENCYID"))
                || !isIsoCurrency(currency)) {
            return Optional.empty();
        }

        return Optional.of(new CurrencyPair(row.string("SECID"), currency, Settlement.valueOf(matcher.group(2))));
    }

    private static Optional<CurrencySnapshot> rateOf(
            Board board,
            CurrencyPair pair,
            IssTable.Row securities,
            IssTable.Row marketData,
            Instant fetchedAt
    ) {
        BigDecimal units = Optional.ofNullable(securities.decimal("FACEVALUE"))
                .filter(MoexCurrencyRateParser::isPositive)
                .orElse(BigDecimal.ONE);

        BigDecimal todayPrice = Stream.of(marketData.decimal("WAPRICE"), marketData.decimal("LAST"))
                .filter(MoexCurrencyRateParser::isPositive)
                .findFirst()
                .orElse(null);
        BigDecimal previousDayPrice = Stream.of(securities.decimal("PREVWAPRICE"), securities.decimal("PREVPRICE"))
                .filter(MoexCurrencyRateParser::isPositive)
                .findFirst()
                .orElse(null);

        BigDecimal price = todayPrice != null ? todayPrice : previousDayPrice;
        if (price == null) {
            return Optional.empty();
        }

        Instant relevantAt = todayPrice != null
                ? toInstant(marketData.dateTime("SYSTIME"), fetchedAt)
                : toInstant(atEndOfDay(securities.date("PREVDATE")), fetchedAt);

        return Optional.of(CurrencySnapshot.builder()
                .currency(pair.currency())
                .rateToRub(price.divide(units, MathContext.DECIMAL64).stripTrailingZeros())
                .source(sourceOf(board, pair.settlement()))
                .relevantAt(relevantAt)
                .fetchedAt(fetchedAt)
                .build());
    }

    private static CurrencySnapshot.Source sourceOf(Board board, Settlement settlement) {
        if (board == Board.NEGOTIATED_DEALS) {
            return CurrencySnapshot.Source.MOEX_NEGOTIATED_DEALS;
        }

        return settlement == Settlement.TOM
                ? CurrencySnapshot.Source.MOEX_CETS_TOM
                : CurrencySnapshot.Source.MOEX_CETS_TOD;
    }

    /**
     * @return e.g. USD for {@code USD/RUB}; {@code null} if the code is not of a rate to ruble
     */
    private static String currencyOfIndicativeRate(String secId) {
        if (secId == null || secId.length() != 3 + INDICATIVE_RATE_SUFFIX.length()
                || !secId.toUpperCase(Locale.ROOT).endsWith(INDICATIVE_RATE_SUFFIX)) {
            return null;
        }

        return secId.substring(0, 3).toUpperCase(Locale.ROOT);
    }

    private static boolean isIsoCurrency(String code) {
        try {
            Currency.getInstance(code);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static Instant relevantAt(IssTable.Row row) {
        LocalTime time = Objects.requireNonNullElse(row.time("tradetime"), LocalTime.MIDNIGHT);
        return LocalDateTime.of(row.date("tradedate"), time).atZone(MoexBondParser.MOSCOW).toInstant();
    }

    private static LocalDateTime atEndOfDay(LocalDate date) {
        return date == null ? null : date.atTime(LocalTime.of(23, 59, 59));
    }

    private static Instant toInstant(LocalDateTime moscowTime, Instant fallback) {
        return moscowTime == null ? fallback : moscowTime.atZone(MoexBondParser.MOSCOW).toInstant();
    }

    private static boolean isPositive(BigDecimal value) {
        return value != null && value.signum() > 0;
    }

    private record PricedPair(CurrencyPair pair, CurrencySnapshot rate) {
    }
}
