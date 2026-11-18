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
 * Fixtures are real MOEX ISS responses recorded on 2026-11-16 with the same parameters as {@code MoexIssClient} uses
 */
class MoexBondParserTest {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Instant FETCHED_AT = Instant.parse("2026-11-16T16:41:00Z");
    private static final MoexBondParser.SecurityInfo TQOB = new MoexBondParser.SecurityInfo(
            "stock",
            "bonds",
            "TQOB",
            Map.of("COUPONFREQUENCY", "2", "INITIALFACEVALUE", "1000")
    );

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
    void parsesFixedCouponBond() {
        MoexBondParser.ParsedBond parsedBond = parse("SU26238RMFS4", "RU000A1038V6");
        InstrumentSnapshot instrument = parsedBond.instrumentSnapshot();
        BondSnapshot bond = parsedBond.bondSnapshot();

        assertEquals(InstrumentSnapshot.InstrumentType.BOND, instrument.getType());
        assertEquals("RU000A1038V6", instrument.getIsin());
        assertEquals("SU26238RMFS4", instrument.getSecId());
        assertEquals("TQOB", instrument.getBoardId());
        assertEquals("MOEX ISS", instrument.getSource());
        assertEquals(FETCHED_AT, instrument.getFetchedAt());

        assertEquals(LocalDate.parse("2026-11-16"), bond.getTradeDate());
        assertEquals(LocalDate.parse("2026-11-17"), bond.getSettleDate());
        assertEquals(LocalDate.parse("2041-05-15"), bond.getMaturityDate());
        assertEquals("RUB", bond.getFaceCurrency());
        assertEquals("RUB", bond.getSettlementCurrency());
        assertDecimal("1000", bond.getFaceValue());
        assertDecimal("1000", bond.getInitialFaceValue());
        assertEquals(1, bond.getLotSize());
        assertDecimal("32.48", bond.getAccruedInterest());

        // price, yield and duration are taken together from marketdata_yields
        assertDecimal("51.445", bond.getCleanPrice());
        assertEquals(BondSnapshot.PriceSource.MARKETDATA_YIELDS_PRICE, bond.getPriceSource());
        assertDecimal("16.2808", bond.getEffectiveYield());
        assertEquals(2442, bond.getDurationDays());
        assertEquals(LocalDate.parse("2041-05-15"), bond.getYieldDate());
        assertEquals("MATDATE", bond.getYieldDateType());

        assertEquals(BondSnapshot.CouponType.FIXED, bond.getCouponType());
        assertEquals(2, bond.getCouponFrequency());
        assertEquals(182, bond.getCouponPeriodDays());
        assertDecimal("35.4", bond.getCouponValue());
        assertEquals(LocalDate.parse("2026-12-02"), bond.getNextCouponDate());
    }

    @Test
    void keepsOnlyCashFlowsAfterSettleDateInPaymentOrder() {
        BondSnapshot bond = parse("SU26238RMFS4", "RU000A1038V6").bondSnapshot();
        List<BondCashFlow> cashFlows = bond.getCashFlows();

        assertEquals(31, cashFlows.size());
        assertTrue(cashFlows.stream().allMatch(cashFlow -> cashFlow.getPaymentDate().isAfter(bond.getSettleDate())));
        assertTrue(cashFlows.stream().allMatch(cashFlow -> cashFlow.getBondSnapshot() == bond));

        BondCashFlow firstCoupon = cashFlows.getFirst();
        assertEquals(BondCashFlow.Type.COUPON, firstCoupon.getType());
        assertEquals(LocalDate.parse("2026-12-02"), firstCoupon.getPaymentDate());
        assertEquals(LocalDate.parse("2026-06-03"), firstCoupon.getStartDate());
        assertDecimal("35.4", firstCoupon.getAmount());
        assertDecimal("7.1", firstCoupon.getRatePercent());

        BondCashFlow redemption = cashFlows.getLast();
        assertEquals(BondCashFlow.Type.AMORTIZATION, redemption.getType());
        assertEquals(LocalDate.parse("2041-05-15"), redemption.getPaymentDate());
        assertDecimal("1000", redemption.getAmount());
    }

    @Test
    void keepsAccruedInterestInSettlementCurrency() {
        // Face value, price and coupons are in CNY, but accrued interest is in rubles
        BondSnapshot bond = parse("RU000A10DQA8", "RU000A10DQA8").bondSnapshot();

        assertEquals("CNY", bond.getFaceCurrency());
        assertEquals("RUB", bond.getSettlementCurrency());
        assertDecimal("10000", bond.getFaceValue());
        assertDecimal("3778.827065", bond.getAccruedInterest());
        assertDecimal("349.04", bond.getCouponValue());
        assertDecimal("97.375", bond.getCleanPrice());
    }

    @Test
    void keepsUnknownCouponsOfFloater() {
        BondSnapshot bond = parse("SU29013RMFS8", "RU000A101KT1").bondSnapshot();

        assertEquals(BondSnapshot.CouponType.FLOATER, bond.getCouponType());
        assertTrue(bond.getCashFlows().stream()
                .filter(cashFlow -> cashFlow.getType() == BondCashFlow.Type.COUPON)
                .allMatch(coupon -> coupon.getAmount() == null));
        // marketdata reports 0 yield and duration for the floater; marketdata_yields has real values
        assertEquals(BondSnapshot.PriceSource.MARKETDATA_YIELDS_PRICE, bond.getPriceSource());
        assertDecimal("15.4831", bond.getEffectiveYield());
        assertEquals(1080, bond.getDurationDays());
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
    void takesPreviousDayPriceWithoutTradesToday() {
        JsonNode board = json("""
                {"securities": {"columns": ["SECID", "FACEUNIT", "CURRENCYID", "FACEVALUE", "ACCRUEDINT",
                                            "SETTLEDATE", "PREVWAPRICE", "YIELDATPREVWAPRICE", "PREVPRICE"],
                                "data": [["X", "SUR", "SUR", 1000, 10.5, "2026-11-17", 99.5, 15.1, 99.4]]},
                 "marketdata": {"columns": ["LAST", "YIELD", "DURATION"], "data": [[null, 0, 0]]},
                 "marketdata_yields": {"columns": ["PRICE", "EFFECTIVEYIELD", "DURATION"], "data": []}}
                """);

        BondSnapshot bond = parser.parseBond(security("X", "X"), TQOB, board, json("{}"), FETCHED_AT).bondSnapshot();

        assertDecimal("99.5", bond.getCleanPrice());
        assertEquals(BondSnapshot.PriceSource.PREVWAPRICE, bond.getPriceSource());
        assertDecimal("15.1", bond.getEffectiveYield());
        assertNull(bond.getDurationDays());
        assertEquals(BondSnapshot.CouponType.NO_COUPON, bond.getCouponType());
    }

    @Test
    void throwsIfBondHasNoPrice() {
        JsonNode board = json("""
                {"securities": {"columns": ["SECID", "FACEUNIT", "FACEVALUE", "SETTLEDATE"],
                                "data": [["X", "SUR", 1000, "2026-11-17"]]}}
                """);

        assertThrows(
                MarketDataUnavailableException.class,
                () -> parser.parseBond(security("X", "X"), TQOB, board, json("{}"), FETCHED_AT)
        );
    }

    @Test
    void rejectsInstrumentsOtherThanBonds() {
        MoexBondParser.SecurityInfo shares = new MoexBondParser.SecurityInfo("stock", "shares", "TQBR", Map.of());

        assertThrows(
                UnsupportedInstrumentException.class,
                () -> parser.parseBond(security("SBER", "RU0009029540"), shares, json("{}"), json("{}"), FETCHED_AT)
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
        return parser.parseBond(
                security(secId, isin),
                TQOB,
                fixture("board_" + secId),
                fixture("bondization_" + secId),
                FETCHED_AT
        );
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
