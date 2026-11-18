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
     * MOEX field the clean price was taken from, ordered by priority
     */
    public enum PriceSource {
        /** Price MOEX used to calculate effective yield and duration ({@code marketdata_yields.PRICE}) */
        MARKETDATA_YIELDS_PRICE,
        /** Last trade price, with yield and duration at it */
        LAST,
        /** Current price */
        LCURRENTPRICE,
        /** Market price of the current day */
        MARKETPRICETODAY,
        /** Market price of the previous trading day */
        MARKETPRICE,
        /** Weighted average price of the previous trading day, with yield at it */
        PREVWAPRICE,
        /** Last trade price of the previous trading day */
        PREVPRICE,
        /** Official closing price of the previous trading day */
        PREVLEGALCLOSEPRICE
    }

    @Id
    private UUID instrumentSnapshotId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "instrument_snapshot_id")
    private InstrumentSnapshot instrumentSnapshot;

    private LocalDate tradeDate;

    /**
     * Cash flows paid after this date belong to a buyer of the bond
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
     * Macaulay duration at {@link #cleanPrice}, days. {@code null} if MOEX has not calculated it for the price.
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
