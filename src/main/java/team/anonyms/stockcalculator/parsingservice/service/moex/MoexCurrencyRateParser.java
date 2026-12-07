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
import java.util.Comparator;
import java.util.Currency;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.BinaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Converts MOEX ISS responses with exchange rates into currency snapshots (not persisted yet)
 */
@ApplicationScoped
public class MoexCurrencyRateParser {
    private static final String INDICATIVE_RATE_SUFFIX = "/RUB";
    private static final String CURRENCY_PAIR_SUFFIX = "RUB_TOM";

    /**
     * @return the latest indicative rate of the currency, if MOEX publishes it
     */
    public Optional<CurrencySnapshot> parseIndicativeRate(JsonNode response, String currency, Instant fetchedAt) {
        return Optional.ofNullable(parseIndicativeRates(response, fetchedAt).get(currency));
    }

    /**
     * @return the latest indicative rate of every currency MOEX publishes it for, by currency
     */
    public Map<String, CurrencySnapshot> parseIndicativeRates(JsonNode response, Instant fetchedAt) {
        Map<String, CurrencySnapshot> rates = new TreeMap<>();

        for (IssTable.Row row : IssTable.of(response, "securities").rows()) {
            String currency = currencyOf(row.string("secid"), INDICATIVE_RATE_SUFFIX);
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
     * Pairs are quoted for {@code FACEVALUE} units of the currency, e.g. 100 KZT, so the price is divided by it
     *
     * @return the rate from today's weighted average price, or from the previous day if there are no trades today
     */
    public Optional<CurrencySnapshot> parseCurrencyPairRate(JsonNode response, String currency, Instant fetchedAt) {
        Optional<IssTable.Row> securities = IssTable.of(response, "securities").firstRow();
        if (securities.isEmpty()) {
            return Optional.empty();
        }

        return rateOf(currency, securities.get(), IssTable.of(response, "marketdata").firstRowOrEmpty(), fetchedAt);
    }

    /**
     * Takes the rates of {@code <CURRENCY>RUB_TOM} pairs of the currency market board, the same as
     * {@link #parseCurrencyPairRate} does for one pair. Precious metals are traded on the board too, but they are not
     * currencies: e.g. GLD is not an ISO 4217 code, so they are skipped.
     *
     * @param securitiesResponse the {@code securities} block of the board
     * @param marketDataResponse the {@code marketdata} block of the board
     * @return rate of every currency with a price today or on the previous day, by currency
     */
    public Map<String, CurrencySnapshot> parseCurrencyPairRates(
            JsonNode securitiesResponse,
            JsonNode marketDataResponse,
            Instant fetchedAt
    ) {
        IssTable marketDataTable = IssTable.of(marketDataResponse, "marketdata");
        Map<String, IssTable.Row> marketDataBySecId = marketDataTable.rows().stream()
                .filter(row -> row.string("SECID") != null)
                .collect(Collectors.toMap(row -> row.string("SECID"), row -> row, (first, second) -> first));

        Map<String, CurrencySnapshot> rates = new TreeMap<>();
        for (IssTable.Row securities : IssTable.of(securitiesResponse, "securities").rows()) {
            String secId = securities.string("SECID");
            String currency = currencyOf(secId, CURRENCY_PAIR_SUFFIX);

            if (currency == null
                    || !currency.equals(securities.string("FACEUNIT"))
                    || !CurrencySnapshot.RUB.equals(securities.string("CURRENCYID"))
                    || !isIsoCurrency(currency)) {
                continue;
            }

            IssTable.Row marketData = Objects.requireNonNullElseGet(
                    marketDataBySecId.get(secId),
                    marketDataTable::emptyRow
            );

            rateOf(currency, securities, marketData, fetchedAt).ifPresent(rate -> rates.put(currency, rate));
        }

        return rates;
    }

    private static Optional<CurrencySnapshot> rateOf(
            String currency,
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
                .currency(currency)
                .rateToRub(price.divide(units, MathContext.DECIMAL64).stripTrailingZeros())
                .source(CurrencySnapshot.Source.MOEX_CETS_TOM)
                .relevantAt(relevantAt)
                .fetchedAt(fetchedAt)
                .build());
    }

    /**
     * @return e.g. USD for {@code USD/RUB} or {@code USDRUB_TOM}; {@code null} if the code is not of a pair to ruble
     */
    private static String currencyOf(String secId, String suffix) {
        if (secId == null || secId.length() != 3 + suffix.length()
                || !secId.toUpperCase(Locale.ROOT).endsWith(suffix)) {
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
}
