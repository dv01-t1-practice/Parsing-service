package team.anonyms.stockcalculator.parsingservice.entity.snapshot;

import io.smallrye.common.constraint.NotNull;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;

@Entity
@Getter
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Builder
@Table(name = "bond_snapshots")
public class BondSnapshot extends InstrumentDetails {
    public enum CouponType {
        NO_COUPON,
        FIXED,
        FLOATER
    }

    public enum PaymentPeriod {
        NO_PERIOD,
        ONCE_IN_QUARTER,
        ONCE_IN_HALF_YEAR,
        ONCE_IN_YEAR
    }

    @Setter
    @Id
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    private InstrumentSnapshot instrumentSnapshot;

    @Enumerated(EnumType.STRING)
    @NotNull
    private CouponType couponType;

    @Enumerated(EnumType.STRING)
    @NotNull
    private PaymentPeriod paymentPeriod;

    @Setter
    @NotNull
    private BigDecimal couponIncomePerPeriod;

    @Setter
    @NotNull
    private BigDecimal accruedCouponIncome;

    @Setter
    @NotNull
    private BigDecimal modifiedDuration;

    @Setter
    @NotNull
    private BigDecimal convexity;
}
