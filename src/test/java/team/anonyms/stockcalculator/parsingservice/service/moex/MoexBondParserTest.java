package team.anonyms.stockcalculator.parsingservice.service.moex;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.BondCashFlow;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.BondSnapshot;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.InstrumentSnapshot;
import team.anonyms.stockcalculator.parsingservice.exception.InstrumentNotFoundException;
import team.anonyms.stockcalculator.parsingservice.exception.MarketDataUnavailableException;
import team.anonyms.stockcalculator.parsingservice.exception.UnsupportedInstrumentException;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Fixtures are real MOEX ISS responses recorded with the same parameters as {@code MoexIssClient} uses: search and
 * security on 2026-11-16, the others on 2026-12-16 (history till 2026-12-15)
 */
class MoexBondParserTest {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Instant FETCHED_AT = Instant.parse("2026-12-16T12:57:00Z");
    private static final MoexBondParser.SecurityInfo TQOB = new MoexBondParser.SecurityInfo(
            "stock",
            "bonds",
            "TQOB",
            Map.of("COUPONFREQUENCY", "2", "INITIALFACEVALUE", "1000")
    );
    private static final String HISTORY_COLUMNS = """
            "columns": ["TRADEDATE", "LEGALCLOSEPRICE", "WAPRICE", "YIELDATWAP", "CLOSE", "YIELDCLOSE",
                        "MARKETPRICE3", "ACCINT", "FACEVALUE"]""";

    private final MoexBondParser parser = new MoexBondParser();

    @Test
    void findsSecurityCodeByIsin() {
        MoexBondParser.IssSecurity security = parser.findSecurity(fixture("search_RU000A1038V6"), "RU000A1038V6");

        assertEquals("SU26238RMFS4", security.secId());
        assertEquals("RU000A1038V6", security.isin());
        assertEquals("TQOB", security.primaryBoardId());
        assertTrue(security.traded());
    }

    @Test
    void throwsIfNothingMatchesIsinExactly() {
        assertThrows(
                InstrumentNotFoundException.class,
                () -> parser.findSecurity(fixture("search_RU000A1038V6"), "RU000A1038V7")
        );
    }

    @Test
    void takesPrimaryBoardAndDescription() {
        MoexBondParser.SecurityInfo info = parser.parseSecurityInfo(
                fixture("security_SU26238RMFS4"),
                security("SU26238RMFS4", "RU000A1038V6")
        );

        assertEquals("stock", info.engine());
        assertEquals("bonds", info.market());
        assertEquals("TQOB", info.boardId());
        assertEquals("2", info.description().get("COUPONFREQUENCY"));
        assertTrue(info.isBond());
    }

    @Test
    void parsesFixedCouponBondAtEndOfTradingDay() {
        MoexBondParser.ParsedBond parsedBond = parse("SU26238RMFS4", "RU000A1038V6");
        InstrumentSnapshot instrument = parsedBond.instrumentSnapshot();
        BondSnapshot bond = parsedBond.bondSnapshot();

        assertEquals(InstrumentSnapshot.InstrumentType.BOND, instrument.getType());
        assertEquals("RU000A1038V6", instrument.getIsin());
        assertEquals("SU26238RMFS4", instrument.getSecId());
        assertEquals("TQOB", instrument.getBoardId());
        assertEquals("MOEX ISS", instrument.getSource());
        assertEquals(FETCHED_AT, instrument.getFetchedAt());

        assertEquals(LocalDate.parse("2026-12-15"), bond.getTradeDate());
        assertEquals(LocalDate.parse("2026-12-15"), bond.getSettleDate());
        assertEquals(LocalDate.parse("2041-05-15"), bond.getMaturityDate());
        assertEquals("RUB", bond.getFaceCurrency());
        assertEquals("RUB", bond.getSettlementCurrency());
        assertDecimal("1000", bond.getFaceValue());
        assertDecimal("1000", bond.getInitialFaceValue());
        assertEquals(1, bond.getLotSize());
        assertDecimal("2.53", bond.getAccruedInterest());

        // The official closing price has no yield and duration published at it
        assertDecimal("49.825", bond.getCleanPrice());
        assertEquals(BondSnapshot.PriceSource.LEGALCLOSEPRICE, bond.getPriceSource());
        assertNull(bond.getEffectiveYield());
        assertNull(bond.getDurationDays());
        assertEquals(LocalDate.parse("2041-05-15"), bond.getYieldDate());
        assertEquals("MATDATE", bond.getYieldDateType());

        assertEquals(BondSnapshot.CouponType.FIXED, bond.getCouponType());
        assertEquals(2, bond.getCouponFrequency());
        assertEquals(182, bond.getCouponPeriodDays());
        assertDecimal("35.4", bond.getCouponValue());
        assertEquals(LocalDate.parse("2027-06-02"), bond.getNextCouponDate());
    }

    @Test
    void parsesCashFlowsInPaymentOrder() {
        BondSnapshot bond = parse("SU26238RMFS4", "RU000A1038V6").bondSnapshot();
        List<BondCashFlow> cashFlows = bond.getCashFlows();

        assertEquals(30, cashFlows.size());
        assertTrue(cashFlows.stream().allMatch(cashFlow -> cashFlow.getBondSnapshot() == bond));

        BondCashFlow firstCoupon = cashFlows.getFirst();
        assertEquals(BondCashFlow.Type.COUPON, firstCoupon.getType());
        assertEquals(LocalDate.parse("2027-06-02"), firstCoupon.getPaymentDate());
        assertEquals(LocalDate.parse("2026-12-02"), firstCoupon.getStartDate());
        assertDecimal("35.4", firstCoupon.getAmount());
        assertDecimal("7.1", firstCoupon.getRatePercent());

        BondCashFlow redemption = cashFlows.getLast();
        assertEquals(BondCashFlow.Type.AMORTIZATION, redemption.getType());
        assertEquals(LocalDate.parse("2041-05-15"), redemption.getPaymentDate());
        assertDecimal("1000", redemption.getAmount());
    }

    @Test
    void keepsOnlyCashFlowsPaidAfterTradingDay() {
        // The coupon paid on the trading day itself belongs to a former holder: accrued interest of the day is 0
        JsonNode history = json("""
                {"history": {%s, "data": [["2026-12-09", 95.202, 95.127, 8.14, 93.553, 8.48, 95.124, 0, 10000]]}}
                """.formatted(HISTORY_COLUMNS));
        JsonNode bondization = json("""
                {"coupons": {"columns": ["coupondate", "startdate", "facevalue", "value", "valueprc"],
                             "data": [["2026-06-10", "2025-12-10", 10000, 349.04, 7],
                                      ["2026-12-09", "2026-06-10", 10000, 349.04, 7],
                                      ["2027-06-09", "2026-12-09", 10000, 349.04, 7]]}}
                """);

        BondSnapshot bond = parseWith("RU000A10DQA8", history, bondization);

        assertEquals(LocalDate.parse("2026-12-09"), bond.getSettleDate());
        assertDecimal("0", bond.getAccruedInterest());
        assertEquals(
                List.of(LocalDate.parse("2027-06-09")),
                bond.getCashFlows().stream().map(BondCashFlow::getPaymentDate).toList()
        );
    }

    @Test
    void keepsAccruedInterestInSettlementCurrency() {
        // Face value, price and coupons are in CNY, but accrued interest is in rubles
        BondSnapshot bond = parse("RU000A10DQA8", "RU000A10DQA8").bondSnapshot();

        assertEquals("CNY", bond.getFaceCurrency());
        assertEquals("RUB", bond.getSettlementCurrency());
        assertDecimal("10000", bond.getFaceValue());
        assertDecimal("142.6791", bond.getAccruedInterest());
        assertDecimal("349.04", bond.getCouponValue());
        assertDecimal("94.711", bond.getCleanPrice());
    }

    @Test
    void keepsUnknownCouponsOfFloater() {
        BondSnapshot bond = parse("SU29013RMFS8", "RU000A101KT1").bondSnapshot();

        assertEquals(BondSnapshot.CouponType.FLOATER, bond.getCouponType());
        assertTrue(bond.getCashFlows().stream()
                .filter(cashFlow -> cashFlow.getType() == BondCashFlow.Type.COUPON)
                .allMatch(coupon -> coupon.getAmount() == null));
        assertDecimal("98.2", bond.getCleanPrice());
        assertEquals(BondSnapshot.PriceSource.LEGALCLOSEPRICE, bond.getPriceSource());
    }

    @Test
    void parsesAmortizationsOfOutstandingFaceValue() {
        BondSnapshot bond = parse("SU46012RMFS9", "RU0002868001").bondSnapshot();

        BigDecimal amortized = bond.getCashFlows().stream()
                .filter(cashFlow -> cashFlow.getType() == BondCashFlow.Type.AMORTIZATION)
                .map(BondCashFlow::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        assertDecimal("825", bond.getFaceValue());
        assertDecimal("825", amortized);
    }

    @Test
    void takesFaceValueOfTradingDay() {
        // The bond is amortized after the trading day: the board already shows the face value after it
        JsonNode history = json("""
                {"history": {%s, "data": [["2026-12-15", 91.815, 91.868, 8.11, 92, 8.04, 91.29, 0.31, 1000]]}}
                """.formatted(HISTORY_COLUMNS));

        BondSnapshot bond = parseWith("SU46012RMFS9", history, json("{}"));

        assertDecimal("1000", bond.getFaceValue());
    }

    @Test
    void takesWeightedAveragePriceWithYieldWithoutClosingPrice() {
        JsonNode history = json("""
                {"history": {%s, "data": [["2026-12-15", null, 99.5, 15.1, 99.4, 15.2, 99.6, 10.5, 1000]]}}
                """.formatted(HISTORY_COLUMNS));

        MoexBondParser.EndOfDay endOfDay = parser.parseEndOfDay(history, security("X", "X"), TQOB);

        assertEquals(LocalDate.parse("2026-12-15"), endOfDay.tradeDate());
        assertDecimal("99.5", endOfDay.cleanPrice());
        assertEquals(BondSnapshot.PriceSource.WAPRICE, endOfDay.priceSource());
        assertDecimal("15.1", endOfDay.effectiveYield());
        assertDecimal("10.5", endOfDay.accruedInterest());
        assertDecimal("1000", endOfDay.faceValue());
    }

    @Test
    void takesLatestTradingDayWithPrice() {
        // A day without trades still has the official closing price; a day without any price is skipped
        JsonNode history = json("""
                {"history": {%s, "data": [["2026-12-10", 91.568, null, null, null, null, 91.34, 0.29, 825],
                                          ["2026-12-15", null, null, null, null, null, null, 0.31, 825],
                                          ["2026-12-11", 91.203, 91.882, 8.08, 91.203, 8.45, 91.337, 0.3, 825]]}}
                """.formatted(HISTORY_COLUMNS));

        MoexBondParser.EndOfDay endOfDay = parser.parseEndOfDay(history, security("X", "X"), TQOB);

        assertEquals(LocalDate.parse("2026-12-11"), endOfDay.tradeDate());
        assertDecimal("91.203", endOfDay.cleanPrice());
        assertEquals(BondSnapshot.PriceSource.LEGALCLOSEPRICE, endOfDay.priceSource());
        assertNull(endOfDay.effectiveYield());
        assertDecimal("0.3", endOfDay.accruedInterest());
    }

    @Test
    void throwsIfNoTradingDayHasPrice() {
        JsonNode history = json("""
                {"history": {%s, "data": [["2026-12-15", null, null, 0, null, 0, null, 0.31, 825]]}}
                """.formatted(HISTORY_COLUMNS));

        assertThrows(
                MarketDataUnavailableException.class,
                () -> parser.parseEndOfDay(history, security("X", "X"), TQOB)
        );
        assertThrows(
                MarketDataUnavailableException.class,
                () -> parser.parseEndOfDay(json("{}"), security("X", "X"), TQOB)
        );
    }

    @Test
    void rejectsInstrumentsOtherThanBonds() {
        MoexBondParser.SecurityInfo shares = new MoexBondParser.SecurityInfo("stock", "shares", "TQBR", Map.of());
        MoexBondParser.EndOfDay endOfDay = new MoexBondParser.EndOfDay(
                LocalDate.parse("2026-12-15"),
                new BigDecimal("300"),
                BondSnapshot.PriceSource.LEGALCLOSEPRICE,
                null,
                null,
                null
        );

        assertThrows(
                UnsupportedInstrumentException.class,
                () -> parser.parseBond(
                        security("SBER", "RU0009029540"),
                        shares,
                        json("{}"),
                        endOfDay,
                        json("{}"),
                        FETCHED_AT
                )
        );
    }

    @Test
    void normalizesMoexRubleCode() {
        assertEquals("RUB", MoexBondParser.normalizeCurrency("SUR"));
        assertEquals("RUB", MoexBondParser.normalizeCurrency("rub"));
        assertEquals("USD", MoexBondParser.normalizeCurrency("USD"));
        assertNull(MoexBondParser.normalizeCurrency(" "));
    }

    private MoexBondParser.ParsedBond parse(String secId, String isin) {
        MoexBondParser.IssSecurity security = security(secId, isin);

        return parser.parseBond(
                security,
                TQOB,
                fixture("board_" + secId),
                parser.parseEndOfDay(fixture("history_" + secId), security, TQOB),
                fixture("bondization_" + secId),
                FETCHED_AT
        );
    }

    private BondSnapshot parseWith(String secId, JsonNode history, JsonNode bondization) {
        MoexBondParser.IssSecurity security = security(secId, secId);

        return parser.parseBond(
                security,
                TQOB,
                fixture("board_" + secId),
                parser.parseEndOfDay(history, security, TQOB),
                bondization,
                FETCHED_AT
        ).bondSnapshot();
    }

    private static MoexBondParser.IssSecurity security(String secId, String isin) {
        return new MoexBondParser.IssSecurity(secId, isin, secId, secId, "stock_bonds", "TQOB", true);
    }

    private static void assertDecimal(String expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, new BigDecimal(expected).compareTo(actual), () -> "expected " + expected + " but was " + actual);
    }

    static JsonNode fixture(String name) {
        try (InputStream inputStream = MoexBondParserTest.class.getResourceAsStream("/moex/" + name + ".json")) {
            return OBJECT_MAPPER.readTree(inputStream);
        } catch (IOException e) {
            throw new IllegalStateException("Fixture cannot be read: " + name, e);
        }
    }

    private static JsonNode json(String json) {
        try {
            return OBJECT_MAPPER.readTree(json);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
