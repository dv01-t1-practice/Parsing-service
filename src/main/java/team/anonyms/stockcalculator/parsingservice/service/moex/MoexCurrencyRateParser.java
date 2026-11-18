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
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Converts MOEX ISS responses with exchange rates into currency snapshots (not persisted yet)
 */
@ApplicationScoped
public class MoexCurrencyRateParser {
    /**
     * @return the latest indicative rate of the currency, if MOEX publishes it
     */
    public Optional<CurrencySnapshot> parseIndicativeRate(JsonNode response, String currency, Instant fetchedAt) {
        String pair = currency + "/RUB";

        return IssTable.of(response, "securities").rows().stream()
                .filter(row -> pair.equalsIgnoreCase(row.string("secid")))
                .filter(row -> isPositive(row.decimal("rate")) && row.date("tradedate") != null)
                .max(Comparator.comparing(MoexCurrencyRateParser::relevantAt))
                .map(row -> CurrencySnapshot.builder()
                        .currency(currency)
                        .rateToRub(row.decimal("rate"))
                        .source(CurrencySnapshot.Source.MOEX_INDICATIVE_RATE)
                        .relevantAt(relevantAt(row))
                        .fetchedAt(fetchedAt)
                        .build());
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

        IssTable.Row marketData = IssTable.of(response, "marketdata").firstRowOrEmpty();
        BigDecimal units = Optional.ofNullable(securities.get().decimal("FACEVALUE"))
                .filter(MoexCurrencyRateParser::isPositive)
                .orElse(BigDecimal.ONE);

        BigDecimal todayPrice = Stream.of(marketData.decimal("WAPRICE"), marketData.decimal("LAST"))
                .filter(MoexCurrencyRateParser::isPositive)
                .findFirst()
                .orElse(null);
        BigDecimal previousDayPrice = Stream.of(
                        securities.get().decimal("PREVWAPRICE"),
                        securities.get().decimal("PREVPRICE")
                )
                .filter(MoexCurrencyRateParser::isPositive)
                .findFirst()
                .orElse(null);

        BigDecimal price = todayPrice != null ? todayPrice : previousDayPrice;
        if (price == null) {
            return Optional.empty();
        }

        Instant relevantAt = todayPrice != null
                ? toInstant(marketData.dateTime("SYSTIME"), fetchedAt)
                : toInstant(atEndOfDay(securities.get().date("PREVDATE")), fetchedAt);

        return Optional.of(CurrencySnapshot.builder()
                .currency(currency)
                .rateToRub(price.divide(units, MathContext.DECIMAL64).stripTrailingZeros())
                .source(CurrencySnapshot.Source.MOEX_CETS_TOM)
                .relevantAt(relevantAt)
                .fetchedAt(fetchedAt)
                .build());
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
