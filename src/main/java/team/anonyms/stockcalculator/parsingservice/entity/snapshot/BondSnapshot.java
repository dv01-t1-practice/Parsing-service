package team.anonyms.stockcalculator.parsingservice.entity.snapshot;

import io.smallrye.common.constraint.NotNull;
import jakarta.persistence.*;
import lombok.*;
import team.anonyms.stockcalculator.parsingservice.entity.CurrencySnapshot;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Pure market data of a bond as published by MOEX ISS. Nothing here is calculated:
 * dirty price, fair value, modified duration, convexity and DV01 are calculated by the risk service.
 * <p>
 * Market data is of the end of the last trading day before the day window the snapshot is taken in, the same moment
 * rates of currencies are snapshotted at (00:00 of the window).
 * <p>
 * Price and coupons are in {@link #faceCurrency}, but accrued interest is in {@link #settlementCurrency}.
 * They differ e.g. for CNY or USD bonds settled in rubles, so both rates to ruble are referenced.
 */
@Entity
@Getter
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Builder
@Table(name = "bond_snapshots")
public class BondSnapshot extends InstrumentDetails {
    public enum CouponType {
        /** Zero-coupon (discount) bond */
        NO_COUPON,
        /** All future coupons are known */
        FIXED,
        /** At least one future coupon is not known yet, e.g. a floater */
        FLOATER
    }

    /**
     * MOEX field of the results of the trading day the clean price was taken from, ordered by priority
     */
    public enum PriceSource {
        /** Official closing price */
        LEGALCLOSEPRICE,
        /** Weighted average price, with yield at it */
        WAPRICE,
        /** Last trade price, with yield at it */
        CLOSE,
        /** Market price (3) */
        MARKETPRICE3
    }

    @Id
    private UUID instrumentSnapshotId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "instrument_snapshot_id")
    private InstrumentSnapshot instrumentSnapshot;

    /**
     * Trading day the market data is of
     */
    private LocalDate tradeDate;

    /**
     * Cash flows paid after this date belong to a buyer of the bond. It is the trading day: accrued interest of the day
     * is accrued up to it.
     */
    @NotNull
    private LocalDate settleDate;

    /**
     * {@code null} for perpetual bonds
     */
    private LocalDate maturityDate;

    private LocalDate offerDate;

    /**
     * ISO 4217 code of face value, price and coupons (MOEX FACEUNIT)
     */
    @NotNull
    private String faceCurrency;

    /**
     * ISO 4217 code of accrued interest (MOEX CURRENCYID)
     */
    @NotNull
    private String settlementCurrency;

    /**
     * {@code null} if {@link #faceCurrency} is RUB
     */
    @Setter
    @ManyToOne(fetch = FetchType.LAZY)
    private CurrencySnapshot faceCurrencySnapshot;

    /**
     * {@code null} if {@link #settlementCurrency} is RUB
     */
    @Setter
    @ManyToOne(fetch = FetchType.LAZY)
    private CurrencySnapshot settlementCurrencySnapshot;

    /**
     * Outstanding face value of one bond on the settle date (it shrinks for amortized bonds and grows for linkers)
     */
    @NotNull
    private BigDecimal faceValue;

    private BigDecimal initialFaceValue;

    @NotNull
    private Integer lotSize;

    /**
     * Percent of {@link #faceValue}
     */
    @NotNull
    private BigDecimal cleanPrice;

    @Enumerated(EnumType.STRING)
    @NotNull
    private PriceSource priceSource;

    /**
     * Accrued coupon income of one bond on the settle date, in {@link #settlementCurrency}
     */
    @NotNull
    private BigDecimal accruedInterest;

    /**
     * Effective yield at {@link #cleanPrice}, percent, annual compounding (MOEX methodology).
     * {@code null} if MOEX has not calculated it for the price.
     */
    private BigDecimal effectiveYield;

    /**
     * Macaulay duration at {@link #cleanPrice}, days. {@code null} if MOEX has not calculated it for the price: MOEX does
     * not tell the price the duration of a trading day is calculated at, so it is {@code null} for snapshots of
     * trading days.
     */
    private Integer durationDays;

    /**
     * Date yield and duration are calculated to: maturity or the nearest offer
     */
    private LocalDate yieldDate;

    private String yieldDateType;

    @Enumerated(EnumType.STRING)
    @NotNull
    private CouponType couponType;

    /**
     * Coupon payments per year
     */
    private Integer couponFrequency;

    private Integer couponPeriodDays;

    /**
     * Current coupon of one bond, in {@link #faceCurrency}
     */
    private BigDecimal couponValue;

    private BigDecimal couponPercent;

    private LocalDate nextCouponDate;

    /**
     * Cash flows paid after {@link #settleDate}
     */
    @Builder.Default
    @OneToMany(mappedBy = "bondSnapshot", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("paymentDate ASC, type ASC")
    private List<BondCashFlow> cashFlows = new ArrayList<>();

    public void addCashFlow(BondCashFlow cashFlow) {
        cashFlow.setBondSnapshot(this);
        cashFlows.add(cashFlow);
    }
}
