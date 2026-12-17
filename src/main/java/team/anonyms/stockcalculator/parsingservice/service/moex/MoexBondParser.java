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
 * chooses which of them to take, e.g. the price when a trading day has no closing price. It never calculates them.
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

    /**
     * Results of a trading day of a bond: the price at the end of the day, and accrued interest and face value of one
     * bond on the day
     *
     * @param accruedInterest in settlement currency; {@code null} if MOEX has not published it
     * @param faceValue {@code null} if MOEX has not published it
     */
    public record EndOfDay(
            LocalDate tradeDate,
            BigDecimal cleanPrice,
            BondSnapshot.PriceSource priceSource,
            BigDecimal effectiveYield,
            BigDecimal accruedInterest,
            BigDecimal faceValue
    ) {
    }

    private record Quote(BigDecimal price, BondSnapshot.PriceSource source, BigDecimal effectiveYield) {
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
                .orElseThrow(() -> new InstrumentNotFoundException(
                        "Instrument with ISIN " + code + " is not found on MOEX"
                ));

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
     * @param historyResponse response of
     * {@code /iss/history/engines/stock/markets/bonds/boards/{board}/securities/{secId}}
     * @return results of the latest trading day of the response that has a price
     * @throws MarketDataUnavailableException if no trading day of the response has a price of the bond
     */
    public EndOfDay parseEndOfDay(JsonNode historyResponse, IssSecurity security, SecurityInfo securityInfo) {
        return IssTable.of(historyResponse, "history").rows().stream()
                .filter(row -> row.date("TRADEDATE") != null)
                .sorted(Comparator.comparing((IssTable.Row row) -> row.date("TRADEDATE")).reversed())
                .flatMap(row -> chooseQuote(row).map(quote -> new EndOfDay(
                        row.date("TRADEDATE"),
                        quote.price(),
                        quote.source(),
                        quote.effectiveYield(),
                        row.decimal("ACCINT"),
                        positiveOrNull(row.decimal("FACEVALUE"))
                )).stream())
                .findFirst()
                .orElseThrow(() -> new MarketDataUnavailableException(
                        "MOEX has no price of the bond at the end of a trading day; isin=" + security.isin()
                                + "; board=" + securityInfo.boardId()
                ));
    }

    /**
     * The snapshot is taken as of the end of the trading day: its price, accrued interest and face value are of the
     * day, and only cash flows paid after it are kept
     *
     * @param boardResponse response of {@code /iss/engines/stock/markets/bonds/boards/{board}/securities/{secId}}
     * @param endOfDay results of the trading day, see {@link #parseEndOfDay}
     * @param bondizationResponse response of {@code /iss/securities/{secId}/bondization}
     * @throws MarketDataUnavailableException if MOEX has no data or face value of the bond
     */
    public ParsedBond parseBond(
            IssSecurity security,
            SecurityInfo securityInfo,
            JsonNode boardResponse,
            EndOfDay endOfDay,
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
        IssTable.Row marketDataYields = IssTable.of(boardResponse, "marketdata_yields").firstRowOrEmpty();
        Map<String, String> description = securityInfo.description();

        // Accrued interest of a trading day is accrued up to the day itself
        LocalDate settleDate = endOfDay.tradeDate();

        BigDecimal faceValue = firstPositive(endOfDay.faceValue(), securities.decimal("FACEVALUE"));
        if (faceValue == null) {
            throw new MarketDataUnavailableException("MOEX has no face value of the bond; isin=" + security.isin());
        }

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
                .tradeDate(endOfDay.tradeDate())
                .settleDate(settleDate)
                .maturityDate(securities.date("MATDATE"))
                .offerDate(securities.date("OFFERDATE"))
                .faceCurrency(faceCurrency)
                .settlementCurrency(settlementCurrency)
                .faceValue(faceValue)
                .initialFaceValue(decimal(description.get("INITIALFACEVALUE")))
                .lotSize(Objects.requireNonNullElse(securities.integer("LOTSIZE"), 1))
                .cleanPrice(endOfDay.cleanPrice())
                .priceSource(endOfDay.priceSource())
                .accruedInterest(Objects.requireNonNullElse(endOfDay.accruedInterest(), BigDecimal.ZERO))
                .effectiveYield(endOfDay.effectiveYield())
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
     * The official closing price is preferred: it is the price of the end of the day, and MOEX publishes it even for a
     * day without trades. Yield is taken only together with the price it was calculated at; the duration of a trading
     * day is never taken, MOEX does not tell the price it is calculated at. The risk service calculates the missing
     * ones. ISS reports 0 instead of null when it has not calculated a yield.
     */
    private static Optional<Quote> chooseQuote(IssTable.Row history) {
        List<Quote> candidates = List.of(
                new Quote(history.decimal("LEGALCLOSEPRICE"), BondSnapshot.PriceSource.LEGALCLOSEPRICE, null),
                new Quote(
                        history.decimal("WAPRICE"),
                        BondSnapshot.PriceSource.WAPRICE,
                        nonZeroOrNull(history.decimal("YIELDATWAP"))
                ),
                new Quote(
                        history.decimal("CLOSE"),
                        BondSnapshot.PriceSource.CLOSE,
                        nonZeroOrNull(history.decimal("YIELDCLOSE"))
                ),
                new Quote(history.decimal("MARKETPRICE3"), BondSnapshot.PriceSource.MARKETPRICE3, null)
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

    private static BigDecimal positiveOrNull(BigDecimal value) {
        return isPositive(value) ? value : null;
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
