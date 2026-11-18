package team.anonyms.stockcalculator.parsingservice.entity.snapshot;

import io.smallrye.common.constraint.NotNull;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One payment of a bond schedule (MOEX bondization). Amounts are per one bond, in the face currency of the bond.
 */
@Entity
@Getter
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Builder
@Table(name = "bond_cash_flows")
public class BondCashFlow {
    public enum Type {
        COUPON,
        /** Repayment of a part of face value, including redemption at maturity */
        AMORTIZATION,
        /** Put/call offer: a possible early redemption at a price of {@link #ratePercent} percent */
        OFFER
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Setter(AccessLevel.PACKAGE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "bond_snapshot_id")
    private BondSnapshot bondSnapshot;

    @Enumerated(EnumType.STRING)
    @NotNull
    private Type type;

    @NotNull
    private LocalDate paymentDate;

    /**
     * Start of the coupon period, coupons only
     */
    private LocalDate startDate;

    private BigDecimal faceValue;

    /**
     * {@code null} if not known yet, e.g. future coupons of a floater
     */
    private BigDecimal amount;

    /**
     * Coupon rate (percent per annum) for coupons, percent of face value for amortizations and offers
     */
    private BigDecimal ratePercent;
}
