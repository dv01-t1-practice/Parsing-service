package team.anonyms.stockcalculator.parsingservice.service.moex;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import team.anonyms.stockcalculator.parsingservice.entity.CurrencySnapshot;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexCurrencyRateParser.Board;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexCurrencyRateParser.CurrencyPair;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexCurrencyRateParser.Settlement;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static team.anonyms.stockcalculator.parsingservice.service.moex.MoexBondParserTest.fixture;

class MoexCurrencyRateParserTest {
    private static final Instant FETCHED_AT = Instant.parse("2026-11-16T16:41:00Z");
    /**
     * The currency market is recorded on 2026-12-08 at 19:49 MSK: the pairs of the order book, the prices of all of them
     * in the order book, then the prices in negotiated deals of the pairs without a price in the order book
     */
    private static final Instant BOARD_FETCHED_AT = Instant.parse("2026-12-08T16:49:17Z");
    /**
     * 23:59:59 MSK of 2026-12-07, the previous trading day of the recorded board
     */
    private static final Instant END_OF_PREVIOUS_DAY = Instant.parse("2026-12-07T20:59:59Z");
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final MoexCurrencyRateParser parser = new MoexCurrencyRateParser();

    @Test
    void takesLatestIndicativeRateOfEveryCurrency() {
        Map<String, CurrencySnapshot> rates = parser.parseIndicativeRates(fixture("indicative_rates"), FETCHED_AT);

        assertEquals(
                Set.of("CAD", "CHF", "CNY", "EUR", "GBP", "HKD", "INR", "JPY", "KZT", "TRY", "USD"),
                rates.keySet()
        );
        // the 19:00 fixing replaces the 14:00 one
        assertEquals(0, new BigDecimal("82.5143").compareTo(rates.get("USD").getRateToRub()));
        assertEquals(Instant.parse("2026-11-16T16:00:00Z"), rates.get("USD").getRelevantAt());
        assertEquals(0, new BigDecimal("0.19").compareTo(rates.get("KZT").getRateToRub()));
        rates.values().forEach(rate -> {
            assertEquals(CurrencySnapshot.Source.MOEX_INDICATIVE_RATE, rate.getSource());
            assertEquals(FETCHED_AT, rate.getFetchedAt());
        });
    }

    @Test
    void findsPairOfEveryCurrencyToRuble() {
        List<CurrencyPair> pairs = parser.parseCurrencyPairs(fixture("currency_board_pairs"));

        // Swaps (USD_TODTOM, USD_TOM1W), other settlements (USDRUB_SPT), precious metals (GLD, SLV, PLD, PLT) and pairs
        // of a currency to another one (USDAED_TOM, EURUSD_TOM) are skipped
        assertEquals(
                Set.of("AED", "AMD", "AZN", "BYN", "CHF", "CNY", "EUR", "GBP", "HKD", "JPY", "KGS", "KZT", "TJS", "TRY",
                        "UAH", "USD", "UZS", "ZAR"),
                pairs.stream().map(CurrencyPair::currency).collect(Collectors.toSet())
        );
        assertEquals(35, pairs.size());

        // Codes of securities do not follow one pattern: pairs are found by their short names
        assertTrue(pairs.contains(new CurrencyPair("USD000UTSTOM", "USD", Settlement.TOM)));
        assertTrue(pairs.contains(new CurrencyPair("USD000000TOD", "USD", Settlement.TOD)));
        assertTrue(pairs.contains(new CurrencyPair("EUR_RUB__TOM", "EUR", Settlement.TOM)));
        // The only pair of hryvnia settles today, although its code ends with TOM
        assertEquals(
                List.of(new CurrencyPair("UAH000000TOM", "UAH", Settlement.TOD)),
                pairs.stream().filter(pair -> pair.currency().equals("UAH")).toList()
        );
    }

    @Test
    void skipsCodesThatAreNotCurrencies() {
        List<CurrencyPair> pairs = parser.parseCurrencyPairs(json("""
                {"securities": {"columns": ["SECID", "SHORTNAME", "FACEUNIT", "CURRENCYID"],
                                "data": [["GLDRUB_TOM", "GLDRUB_TOM", "GLD", "RUB"],
                                         ["CHYRUB_TOM", "CHYRUB_TOM", "CHY", "RUB"],
                                         ["USDRUB_TOM1W", "USD_TOM1W", "USD", "RUB"],
                                         ["USDAED_TOM", "USDAED_TOM", "USD", "AED"],
                                         ["BYNRUB_TOM", "BYNRUB_TOM", "BYN", "RUB"]]}}
                """));

        assertEquals(List.of(new CurrencyPair("BYNRUB_TOM", "BYN", Settlement.TOM)), pairs);
    }

    @Test
    void takesRatesOfOrderBook() {
        Map<String, CurrencySnapshot> rates = parser.parseCurrencyPairRates(
                Board.ORDER_BOOK,
                List.of(fixture("currency_board_rates")),
                BOARD_FETCHED_AT
        );

        // AED, AZN and ZAR have no prices in the order book
        assertEquals(
                Set.of("AMD", "BYN", "CHF", "CNY", "EUR", "GBP", "HKD", "JPY", "KGS", "KZT", "TJS", "TRY", "UAH", "USD",
                        "UZS"),
                rates.keySet()
        );
        rates.values().forEach(rate -> assertEquals(BOARD_FETCHED_AT, rate.getFetchedAt()));

        // Traded today: the weighted average price at the time of the market data
        CurrencySnapshot usd = rates.get("USD");
        assertEquals(0, new BigDecimal("83.8289").compareTo(usd.getRateToRub()));
        assertEquals(Instant.parse("2026-12-08T16:49:16Z"), usd.getRelevantAt());
        assertEquals(CurrencySnapshot.Source.MOEX_CETS_TOM, usd.getSource());

        // Quoted for 100 tenge
        CurrencySnapshot kzt = rates.get("KZT");
        assertEquals(0, new BigDecimal("0.186509").compareTo(kzt.getRateToRub()));
        assertEquals(Instant.parse("2026-12-08T16:15:00Z"), kzt.getRelevantAt());

        // Not traded today: the weighted average price of the previous trading day, quoted for 100 yen
        CurrencySnapshot jpy = rates.get("JPY");
        assertEquals(0, new BigDecimal("0.451721").compareTo(jpy.getRateToRub()));
        assertEquals(END_OF_PREVIOUS_DAY, jpy.getRelevantAt());
        assertEquals(0, new BigDecimal("61.7026").compareTo(rates.get("GBP").getRateToRub()));

        // Hryvnia has only a TOD pair, quoted for 10 hryvnias
        CurrencySnapshot uah = rates.get("UAH");
        assertEquals(0, new BigDecimal("2.11125").compareTo(uah.getRateToRub()));
        assertEquals(CurrencySnapshot.Source.MOEX_CETS_TOD, uah.getSource());
        assertEquals(END_OF_PREVIOUS_DAY, uah.getRelevantAt());

        assertEquals(0, new BigDecimal("0.0055925").compareTo(rates.get("UZS").getRateToRub()));
        assertEquals(0, new BigDecimal("8.43").compareTo(rates.get("TJS").getRateToRub()));
    }

    @Test
    void takesRatesOfNegotiatedDeals() {
        Map<String, CurrencySnapshot> rates = parser.parseCurrencyPairRates(
                Board.NEGOTIATED_DEALS,
                List.of(fixture("currency_negotiated_deals_rates")),
                BOARD_FETCHED_AT
        );

        // AZN and ZAR have no prices on MOEX at all
        assertEquals(Set.of("AED"), rates.keySet());
        CurrencySnapshot aed = rates.get("AED");
        assertEquals(0, new BigDecimal("25").compareTo(aed.getRateToRub()));
        assertEquals(CurrencySnapshot.Source.MOEX_NEGOTIATED_DEALS, aed.getSource());
        assertEquals(END_OF_PREVIOUS_DAY, aed.getRelevantAt());
    }

    @Test
    void prefersTomPairToTodPairInAnyResponse() {
        JsonNode tod = json("""
                {"securities": {"columns": ["SECID", "SHORTNAME", "FACEVALUE", "FACEUNIT", "CURRENCYID", "PREVWAPRICE",
                                            "PREVPRICE", "PREVDATE"],
                                "data": [["USD000000TOD", "USDRUB_TOD", 1, "USD", "RUB", 88.9519, 89.13, "2026-12-07"]]},
                 "marketdata": {"columns": ["SECID", "WAPRICE", "LAST", "SYSTIME"],
                                "data": [["USD000000TOD", 84.1, 84.2, "2026-12-08 14:00:00"]]}}
                """);
        JsonNode tom = json("""
                {"securities": {"columns": ["SECID", "SHORTNAME", "FACEVALUE", "FACEUNIT", "CURRENCYID", "PREVWAPRICE",
                                            "PREVPRICE", "PREVDATE"],
                                "data": [["USD000UTSTOM", "USDRUB_TOM", 1, "USD", "RUB", 83.5717, 83.85, "2026-12-07"]]},
                 "marketdata": {"columns": ["SECID", "WAPRICE", "LAST", "SYSTIME"],
                                "data": [["USD000UTSTOM", null, null, "2026-12-08 10:15:01"]]}}
                """);

        for (List<JsonNode> responses : List.of(List.of(tod, tom), List.of(tom, tod))) {
            CurrencySnapshot usd = parser.parseCurrencyPairRates(Board.ORDER_BOOK, responses, FETCHED_AT).get("USD");

            // The price of the previous day of TOM is preferred to today's price of TOD
            assertEquals(0, new BigDecimal("83.5717").compareTo(usd.getRateToRub()));
            assertEquals(CurrencySnapshot.Source.MOEX_CETS_TOM, usd.getSource());
        }
    }

    @Test
    void takesTodPairIfTomPairHasNoPrice() {
        Map<String, CurrencySnapshot> rates = parser.parseCurrencyPairRates(Board.ORDER_BOOK, List.of(json("""
                {"securities": {"columns": ["SECID", "SHORTNAME", "FACEVALUE", "FACEUNIT", "CURRENCYID", "PREVWAPRICE",
                                            "PREVPRICE", "PREVDATE"],
                                "data": [["AEDRUB_TOM", "AEDRUB_TOM", 1, "AED", "RUB", null, null, "2026-12-07"],
                                         ["AEDRUB_TOD", "AEDRUB_TOD", 1, "AED", "RUB", null, null, "2026-12-07"]]},
                 "marketdata": {"columns": ["SECID", "WAPRICE", "LAST", "SYSTIME"],
                                "data": [["AEDRUB_TOM", null, null, "2026-12-08 10:15:01"],
                                         ["AEDRUB_TOD", null, 22.85, "2026-12-08 12:30:00"]]}}
                """)), FETCHED_AT);

        CurrencySnapshot aed = rates.get("AED");
        // Not a single deal makes a weighted average price: the last price is taken
        assertEquals(0, new BigDecimal("22.85").compareTo(aed.getRateToRub()));
        assertEquals(CurrencySnapshot.Source.MOEX_CETS_TOD, aed.getSource());
        assertEquals(Instant.parse("2026-12-08T09:30:00Z"), aed.getRelevantAt());
    }

    @Test
    void skipsPricesOfSwapsAndMetals() {
        Map<String, CurrencySnapshot> rates = parser.parseCurrencyPairRates(Board.ORDER_BOOK, List.of(json("""
                {"securities": {"columns": ["SECID", "SHORTNAME", "FACEVALUE", "FACEUNIT", "CURRENCYID", "PREVWAPRICE",
                                            "PREVPRICE", "PREVDATE"],
                                "data": [["USD000TODTOM", "USD_TODTOM", 1, "USD", "RUB", 0.0123, 0.0121, "2026-12-07"],
                                         ["GLDRUB_TOM", "GLDRUB_TOM", 1, "GLD", "RUB", 10107.48, 10103, "2026-12-07"]]}}
                """)), FETCHED_AT);

        assertEquals(Set.of(), rates.keySet());
    }

    @Test
    void takesPreviousDayPriceOfPairAbsentFromMarketData() {
        Map<String, CurrencySnapshot> rates = parser.parseCurrencyPairRates(Board.ORDER_BOOK, List.of(json("""
                {"securities": {"columns": ["SECID", "SHORTNAME", "FACEVALUE", "FACEUNIT", "CURRENCYID", "PREVWAPRICE",
                                            "PREVPRICE", "PREVDATE"],
                                "data": [["BYNRUB_TOM", "BYNRUB_TOM", 1, "BYN", "RUB", 27.3967, 27.365, "2026-11-13"]]}}
                """)), FETCHED_AT);

        assertEquals(Set.of("BYN"), rates.keySet());
        assertEquals(0, new BigDecimal("27.3967").compareTo(rates.get("BYN").getRateToRub()));
        assertEquals(Instant.parse("2026-11-13T20:59:59Z"), rates.get("BYN").getRelevantAt());
    }

    private static JsonNode json(String json) {
        try {
            return OBJECT_MAPPER.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
