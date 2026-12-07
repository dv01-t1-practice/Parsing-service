package team.anonyms.stockcalculator.parsingservice.service.moex;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import team.anonyms.stockcalculator.parsingservice.entity.CurrencySnapshot;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static team.anonyms.stockcalculator.parsingservice.service.moex.MoexBondParserTest.fixture;

class MoexCurrencyRateParserTest {
    private static final Instant FETCHED_AT = Instant.parse("2026-11-16T16:41:00Z");
    /**
     * The board of the currency market is recorded on 2026-12-07 at 17:06 MSK, block by block as
     * {@code CurrencyRateService} requests it
     */
    private static final Instant BOARD_FETCHED_AT = Instant.parse("2026-12-07T14:07:00Z");

    private final MoexCurrencyRateParser parser = new MoexCurrencyRateParser();

    @Test
    void takesLatestIndicativeRateOfEveryCurrency() {
        Map<String, CurrencySnapshot> rates = parser.parseIndicativeRates(fixture("indicative_rates"), FETCHED_AT);

        assertEquals(
                Set.of("CAD", "CHF", "CNY", "EUR", "GBP", "HKD", "INR", "JPY", "KZT", "TRY", "USD"),
                rates.keySet()
        );
        assertEquals(0, new BigDecimal("82.5143").compareTo(rates.get("USD").getRateToRub()));
        assertEquals(0, new BigDecimal("0.19").compareTo(rates.get("KZT").getRateToRub()));
        assertEquals(Instant.parse("2026-11-16T16:00:00Z"), rates.get("USD").getRelevantAt());
        rates.values().forEach(rate -> {
            assertEquals(CurrencySnapshot.Source.MOEX_INDICATIVE_RATE, rate.getSource());
            assertEquals(FETCHED_AT, rate.getFetchedAt());
        });
    }

    @Test
    void takesRatesOfCurrencyPairsOfBoard() {
        Map<String, CurrencySnapshot> rates = parser.parseCurrencyPairRates(
                fixture("currency_board_securities"),
                fixture("currency_board_marketdata"),
                BOARD_FETCHED_AT
        );

        // Precious metals (GLD, SLV, PLD, PLT) are not currencies; AED, AZN and ZAR have no prices; USD, EUR and UAH
        // are quoted by other codes, e.g. USD000UTSTOM, and have indicative rates instead
        assertEquals(
                Set.of("AMD", "BYN", "CHF", "CNY", "GBP", "HKD", "JPY", "KGS", "KZT", "TJS", "TRY", "UZS"),
                rates.keySet()
        );

        // Traded today: the weighted average price for 100 tenge at the time of the market data
        CurrencySnapshot kzt = rates.get("KZT");
        assertEquals(0, new BigDecimal("0.184773").compareTo(kzt.getRateToRub()));
        assertEquals(Instant.parse("2026-12-07T14:06:20Z"), kzt.getRelevantAt());
        assertEquals(CurrencySnapshot.Source.MOEX_CETS_TOM, kzt.getSource());
        assertEquals(BOARD_FETCHED_AT, kzt.getFetchedAt());

        // Not traded today: the price of the previous trading day, quoted for 100 yen
        CurrencySnapshot jpy = rates.get("JPY");
        assertEquals(0, new BigDecimal("0.451721").compareTo(jpy.getRateToRub()));
        assertEquals(Instant.parse("2026-12-04T20:59:59Z"), jpy.getRelevantAt());

        assertEquals(0, new BigDecimal("0.0055925").compareTo(rates.get("UZS").getRateToRub()));
        assertEquals(0, new BigDecimal("8.43").compareTo(rates.get("TJS").getRateToRub()));
    }

    @Test
    void takesPreviousDayPriceOfPairAbsentFromMarketData() throws Exception {
        var securities = new ObjectMapper().readTree("""
                {"securities": {"columns": ["SECID", "FACEVALUE", "FACEUNIT", "CURRENCYID", "PREVWAPRICE", "PREVPRICE",
                                            "PREVDATE"],
                                "data": [["BYNRUB_TOM", 1, "BYN", "RUB", 27.3967, 27.365, "2026-11-13"]]}}
                """);

        Map<String, CurrencySnapshot> rates = parser.parseCurrencyPairRates(securities, null, FETCHED_AT);

        assertEquals(0, new BigDecimal("27.3967").compareTo(rates.get("BYN").getRateToRub()));
        assertEquals(Instant.parse("2026-11-13T20:59:59Z"), rates.get("BYN").getRelevantAt());
    }

    @Test
    void takesLatestIndicativeRateOfDay() {
        CurrencySnapshot usd = parser.parseIndicativeRate(fixture("indicative_rates"), "USD", FETCHED_AT).orElseThrow();

        // the 19:00 fixing replaces the 14:00 one
        assertEquals("USD", usd.getCurrency());
        assertEquals(0, new BigDecimal("82.5143").compareTo(usd.getRateToRub()));
        assertEquals(CurrencySnapshot.Source.MOEX_INDICATIVE_RATE, usd.getSource());
        assertEquals(Instant.parse("2026-11-16T16:00:00Z"), usd.getRelevantAt());
        assertEquals(FETCHED_AT, usd.getFetchedAt());
    }

    @Test
    void hasNoIndicativeRateOfUnlistedCurrency() {
        assertTrue(parser.parseIndicativeRate(fixture("indicative_rates"), "BYN", FETCHED_AT).isEmpty());
    }

    @Test
    void dividesCurrencyPairPriceByQuotedUnits() {
        // KZTRUB_TOM is quoted in rubles for 100 tenge
        CurrencySnapshot kzt = parser.parseCurrencyPairRate(
                fixture("currency_pair_KZTRUB_TOM"),
                "KZT",
                FETCHED_AT
        ).orElseThrow();

        assertEquals(0, new BigDecimal("0.188595").compareTo(kzt.getRateToRub()));
        assertEquals(CurrencySnapshot.Source.MOEX_CETS_TOM, kzt.getSource());
        assertEquals(Instant.parse("2026-11-16T16:15:01Z"), kzt.getRelevantAt());
    }

    @Test
    void takesPreviousDayPriceOfCurrencyPairWithoutTradesToday() throws Exception {
        var response = new ObjectMapper().readTree("""
                {"securities": {"columns": ["SECID", "FACEVALUE", "PREVWAPRICE", "PREVPRICE", "PREVDATE"],
                                "data": [["BYNRUB_TOM", 1, 27.3967, 27.365, "2026-11-13"]]},
                 "marketdata": {"columns": ["WAPRICE", "LAST", "SYSTIME"], "data": [[null, null, null]]}}
                """);

        CurrencySnapshot byn = parser.parseCurrencyPairRate(response, "BYN", FETCHED_AT).orElseThrow();

        assertEquals(0, new BigDecimal("27.3967").compareTo(byn.getRateToRub()));
        assertEquals(Instant.parse("2026-11-13T20:59:59Z"), byn.getRelevantAt());
    }
}
