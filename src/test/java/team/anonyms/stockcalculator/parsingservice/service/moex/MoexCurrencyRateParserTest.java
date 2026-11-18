package team.anonyms.stockcalculator.parsingservice.service.moex;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import team.anonyms.stockcalculator.parsingservice.entity.CurrencySnapshot;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static team.anonyms.stockcalculator.parsingservice.service.moex.MoexBondParserTest.fixture;

class MoexCurrencyRateParserTest {
    private static final Instant FETCHED_AT = Instant.parse("2026-11-16T16:41:00Z");

    private final MoexCurrencyRateParser parser = new MoexCurrencyRateParser();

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
