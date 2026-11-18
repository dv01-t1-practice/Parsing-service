package team.anonyms.stockcalculator.parsingservice.service.moex;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.enterprise.context.ApplicationScoped;
import team.anonyms.stockcalculator.parsingservice.entity.CurrencySnapshot;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.BondCashFlow;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.BondSnapshot;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.InstrumentSnapshot;
import team.anonyms.stockcalculator.parsingservice.exception.InstrumentNotFoundException;
import team.anonyms.stockcalculator.parsingservice.exception.MarketDataUnavailableException;
import team.anonyms.stockcalculator.parsingservice.exception.UnsupportedInstrumentException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Function;

/**
 * Converts MOEX ISS responses into snapshot entities (not persisted yet). It copies values as they are and only
 * chooses which of them to take, e.g. the price when there are no trades today. It never calculates them.
 */
@ApplicationScoped
public class MoexBondParser {
    public static final String SOURCE = "MOEX ISS";
    public static final ZoneId MOSCOW = ZoneId.of("Europe/Moscow");

    private static final String BONDS_MARKET = "bonds";

    /**
     * Security found by ISS search
     */
    public record IssSecurity(
            String secId,
            String isin,
            String shortName,
            String name,
            String group,
            String primaryBoardId,
            boolean traded
    ) {
    }

    /**
     * Description of a security and the board its data is taken from
     */
    public record SecurityInfo(String engine, String market, String boardId, Map<String, String> description) {
        public boolean isBond() {
            return BONDS_MARKET.equals(market);
        }
    }

    public record ParsedBond(InstrumentSnapshot instrumentSnapshot, BondSnapshot bondSnapshot) {
    }

    private record Quote(
            BigDecimal price,
            BondSnapshot.PriceSource source,
            BigDecimal effectiveYield,
            Integer durationDays
    ) {
    }

    /**
     * @param code ISIN or MOEX security code
     * @throws InstrumentNotFoundException if nothing matches the code exactly
     */
    public IssSecurity findSecurity(JsonNode searchResponse, String code) {
        List<IssTable.Row> matches = IssTable.of(searchResponse, "securities").rows().stream()
                .filter(row -> code.equalsIgnoreCase(row.string("isin")) || code.equalsIgnoreCase(row.string("secid")))
                .toList();

        IssTable.Row row = matches.stream()
                .min(Comparator
                        .comparing((IssTable.Row match) -> !Integer.valueOf(1).equals(match.integer("is_traded")))
                        .thenComparing(match -> !code.equalsIgnoreCase(match.string("isin"))))
                .orElseThrow(() -> new InstrumentNotFoundException("Instrument is not found on MOEX; isin=" + code));

        return new IssSecurity(
                row.string("secid"),
                Objects.requireNonNullElse(row.string("isin"), row.string("secid")),
                row.string("shortname"),
                row.string("name"),
                row.string("group"),
                row.string("primary_boardid"),
                Integer.valueOf(1).equals(row.integer("is_traded"))
        );
    }

    /**
     * Chooses the primary board of a security: it is where MOEX calculates official prices and yields.
     */
    public SecurityInfo parseSecurityInfo(JsonNode securityResponse, IssSecurity security) {
        Map<String, String> description = new HashMap<>();
        IssTable.of(securityResponse, "description").rows().forEach(row -> {
            String name = row.string("name");
            if (name != null && row.string("value") != null) {
                description.put(name.toUpperCase(Locale.ROOT), row.string("value"));
            }
        });

        List<IssTable.Row> boards = IssTable.of(securityResponse, "boards").rows();
        IssTable.Row board = boards.stream()
                .filter(row -> Integer.valueOf(1).equals(row.integer("is_primary")))
                .findFirst()
                .or(() -> boards.stream()
                        .filter(row -> Objects.equals(row.string("boardid"), security.primaryBoardId()))
                        .findFirst())
                .orElseThrow(() -> new UnsupportedInstrumentException(
                        "Instrument is not traded on MOEX boards; isin=" + security.isin()
                ));

        return new SecurityInfo(
                board.string("engine"),
                board.string("market"),
                board.string("boardid"),
                Map.copyOf(description)
        );
    }

    /**
     * @param boardResponse response of {@code /iss/engines/stock/markets/bonds/boards/{board}/securities/{secId}}
     * @param bondizationResponse response of {@code /iss/securities/{secId}/bondization}
     * @throws MarketDataUnavailableException if MOEX has no price or face value of the bond
     */
    public ParsedBond parseBond(
            IssSecurity security,
            SecurityInfo securityInfo,
            JsonNode boardResponse,
            JsonNode bondizationResponse,
            Instant fetchedAt
    ) {
        if (!securityInfo.isBond()) {
            throw new UnsupportedInstrumentException(
                    "Only bonds are supported; isin=" + security.isin() + "; market=" + securityInfo.market()
            );
        }

        IssTable.Row securities = IssTable.of(boardResponse, "securities").firstRow().orElseThrow(
                () -> new MarketDataUnavailableException(
                        "MOEX has no data of the bond on its board; isin=" + security.isin()
                                + "; board=" + securityInfo.boardId()
                )
        );
        IssTable.Row marketData = IssTable.of(boardResponse, "marketdata").firstRowOrEmpty();
        IssTable.Row marketDataYields = IssTable.of(boardResponse, "marketdata_yields").firstRowOrEmpty();
        IssTable.Row dataVersion = IssTable.of(boardResponse, "dataversion").firstRowOrEmpty();
        Map<String, String> description = securityInfo.description();

        LocalDate settleDate = Objects.requireNonNullElseGet(
                securities.date("SETTLEDATE"),
                () -> LocalDate.ofInstant(fetchedAt, MOSCOW)
        );

        BigDecimal faceValue = firstPositive(
                securities.decimal("FACEVALUEONSETTLEDATE"),
                securities.decimal("FACEVALUE")
        );
        if (faceValue == null) {
            throw new MarketDataUnavailableException("MOEX has no face value of the bond; isin=" + security.isin());
        }

        Quote quote = chooseQuote(securities, marketData, marketDataYields).orElseThrow(
                () -> new MarketDataUnavailableException(
                        "MOEX has no price of the bond; isin=" + security.isin() + "; board=" + securityInfo.boardId()
                )
        );

        String faceCurrency = normalizeCurrency(
                Objects.requireNonNullElse(securities.string("FACEUNIT"), description.get("FACEUNIT"))
        );
        String settlementCurrency = Objects.requireNonNullElse(
                normalizeCurrency(securities.string("CURRENCYID")),
                faceCurrency
        );
        if (faceCurrency == null) {
            throw new MarketDataUnavailableException("MOEX has no currency of the bond; isin=" + security.isin());
        }

        InstrumentSnapshot instrumentSnapshot = InstrumentSnapshot.builder()
                .type(InstrumentSnapshot.InstrumentType.BOND)
                .isin(Objects.requireNonNullElse(securities.string("ISIN"), security.isin()))
                .secId(security.secId())
                .boardId(securityInfo.boardId())
                .shortName(firstNonNull(securities.string("SHORTNAME"), security.shortName(), security.secId()))
                .name(firstNonNull(securities.string("SECNAME"), security.name(), security.secId()))
                .source(SOURCE)
                .fetchedAt(fetchedAt)
                .build();

        List<BondCashFlow> cashFlows = parseCashFlows(bondizationResponse, settleDate);

        BondSnapshot bondSnapshot = BondSnapshot.builder()
                .instrumentSnapshot(instrumentSnapshot)
                .tradeDate(firstNonNull(
                        dataVersion.date("trade_date"),
                        marketData.date("SYSTIME")
                ))
                .settleDate(settleDate)
                .maturityDate(securities.date("MATDATE"))
                .offerDate(securities.date("OFFERDATE"))
                .faceCurrency(faceCurrency)
                .settlementCurrency(settlementCurrency)
                .faceValue(faceValue)
                .initialFaceValue(decimal(description.get("INITIALFACEVALUE")))
                .lotSize(Objects.requireNonNullElse(securities.integer("LOTSIZE"), 1))
                .cleanPrice(quote.price())
                .priceSource(quote.source())
                .accruedInterest(Objects.requireNonNullElse(securities.decimal("ACCRUEDINT"), BigDecimal.ZERO))
                .effectiveYield(quote.effectiveYield())
                .durationDays(quote.durationDays())
                .yieldDate(marketDataYields.date("YIELDDATE"))
                .yieldDateType(marketDataYields.string("YIELDDATETYPE"))
                .couponType(couponType(cashFlows))
                .couponFrequency(integer(description.get("COUPONFREQUENCY")))
                .couponPeriodDays(positiveOrNull(securities.integer("COUPONPERIOD")))
                .couponValue(securities.decimal("COUPONVALUE"))
                .couponPercent(securities.decimal("COUPONPERCENT"))
                .nextCouponDate(securities.date("NEXTCOUPON"))
                .build();

        cashFlows.forEach(bondSnapshot::addCashFlow);

        return new ParsedBond(instrumentSnapshot, bondSnapshot);
    }

    /**
     * MOEX uses SUR (and RUR in older data) for ruble
     */
    public static String normalizeCurrency(String moexCurrency) {
        if (moexCurrency == null || moexCurrency.isBlank()) {
            return null;
        }

        String currency = moexCurrency.trim().toUpperCase(Locale.ROOT);
        return switch (currency) {
            case "SUR", "RUR" -> CurrencySnapshot.RUB;
            default -> currency;
        };
    }

    /**
     * Yield and duration are taken only together with the price they were calculated at.
     * ISS reports 0 instead of null when it has not calculated them.
     */
    private static Optional<Quote> chooseQuote(
            IssTable.Row securities,
            IssTable.Row marketData,
            IssTable.Row marketDataYields
    ) {
        List<Quote> candidates = List.of(
                new Quote(
                        marketDataYields.decimal("PRICE"),
                        BondSnapshot.PriceSource.MARKETDATA_YIELDS_PRICE,
                        nonZeroOrNull(marketDataYields.decimal("EFFECTIVEYIELD")),
                        positiveOrNull(marketDataYields.integer("DURATION"))
                ),
                new Quote(
                        marketData.decimal("LAST"),
                        BondSnapshot.PriceSource.LAST,
                        nonZeroOrNull(marketData.decimal("YIELD")),
                        positiveOrNull(marketData.integer("DURATION"))
                ),
                new Quote(marketData.decimal("LCURRENTPRICE"), BondSnapshot.PriceSource.LCURRENTPRICE, null, null),
                new Quote(
                        marketData.decimal("MARKETPRICETODAY"),
                        BondSnapshot.PriceSource.MARKETPRICETODAY,
                        null,
                        null
                ),
                new Quote(marketData.decimal("MARKETPRICE"), BondSnapshot.PriceSource.MARKETPRICE, null, null),
                new Quote(
                        securities.decimal("PREVWAPRICE"),
                        BondSnapshot.PriceSource.PREVWAPRICE,
                        nonZeroOrNull(securities.decimal("YIELDATPREVWAPRICE")),
                        null
                ),
                new Quote(securities.decimal("PREVPRICE"), BondSnapshot.PriceSource.PREVPRICE, null, null),
                new Quote(
                        securities.decimal("PREVLEGALCLOSEPRICE"),
                        BondSnapshot.PriceSource.PREVLEGALCLOSEPRICE,
                        null,
                        null
                )
        );

        return candidates.stream().filter(quote -> isPositive(quote.price())).findFirst();
    }

    private static List<BondCashFlow> parseCashFlows(JsonNode bondizationResponse, LocalDate settleDate) {
        List<BondCashFlow> cashFlows = new ArrayList<>();

        addCashFlows(cashFlows, bondizationResponse, "coupons", "coupondate", settleDate, row -> BondCashFlow.builder()
                .type(BondCashFlow.Type.COUPON)
                .startDate(row.date("startdate"))
                .faceValue(row.decimal("facevalue"))
                .amount(row.decimal("value"))
                .ratePercent(row.decimal("valueprc")));

        addCashFlows(cashFlows, bondizationResponse, "amortizations", "amortdate", settleDate, row -> BondCashFlow.builder()
                .type(BondCashFlow.Type.AMORTIZATION)
                .faceValue(row.decimal("facevalue"))
                .amount(row.decimal("value"))
                .ratePercent(row.decimal("valueprc")));

        addCashFlows(cashFlows, bondizationResponse, "offers", "offerdate", settleDate, row -> BondCashFlow.builder()
                .type(BondCashFlow.Type.OFFER)
                .faceValue(row.decimal("facevalue"))
                .amount(row.decimal("value"))
                .ratePercent(row.decimal("price")));

        cashFlows.sort(Comparator.comparing(BondCashFlow::getPaymentDate).thenComparing(BondCashFlow::getType));
        return cashFlows;
    }

    /**
     * Only payments after the settle date belong to a buyer of the bond
     */
    private static void addCashFlows(
            List<BondCashFlow> cashFlows,
            JsonNode bondizationResponse,
            String blockName,
            String dateColumn,
            LocalDate settleDate,
            Function<IssTable.Row, BondCashFlow.BondCashFlowBuilder> toCashFlow
    ) {
        for (IssTable.Row row : IssTable.of(bondizationResponse, blockName).rows()) {
            LocalDate paymentDate = row.date(dateColumn);
            if (paymentDate != null && paymentDate.isAfter(settleDate)) {
                cashFlows.add(toCashFlow.apply(row).paymentDate(paymentDate).build());
            }
        }
    }

    private static BondSnapshot.CouponType couponType(List<BondCashFlow> cashFlows) {
        List<BondCashFlow> coupons = cashFlows.stream()
                .filter(cashFlow -> cashFlow.getType() == BondCashFlow.Type.COUPON)
                .toList();

        if (coupons.stream().anyMatch(coupon -> coupon.getAmount() == null)) {
            return BondSnapshot.CouponType.FLOATER;
        }

        return coupons.stream().anyMatch(coupon -> isPositive(coupon.getAmount()))
                ? BondSnapshot.CouponType.FIXED
                : BondSnapshot.CouponType.NO_COUPON;
    }

    private static boolean isPositive(BigDecimal value) {
        return value != null && value.signum() > 0;
    }

    private static BigDecimal firstPositive(BigDecimal... values) {
        return Arrays.stream(values).filter(MoexBondParser::isPositive).findFirst().orElse(null);
    }

    private static BigDecimal nonZeroOrNull(BigDecimal value) {
        return value == null || value.signum() == 0 ? null : value;
    }

    private static Integer positiveOrNull(Integer value) {
        return value == null || value <= 0 ? null : value;
    }

    @SafeVarargs
    private static <T> T firstNonNull(T... values) {
        return Arrays.stream(values).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private static BigDecimal decimal(String value) {
        try {
            return value == null ? null : new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer integer(String value) {
        BigDecimal decimal = decimal(value);
        return decimal == null ? null : decimal.intValue();
    }
}
