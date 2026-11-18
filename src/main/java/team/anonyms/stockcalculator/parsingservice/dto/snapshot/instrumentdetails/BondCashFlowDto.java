package team.anonyms.stockcalculator.parsingservice.dto.snapshot.instrumentdetails;

import io.quarkus.runtime.annotations.RegisterForReflection;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * @param type COUPON, AMORTIZATION or OFFER
 * @param amount one bond, in face currency; {@code null} if not known yet (e.g. future coupons of a floater)
 * @param ratePercent coupon rate (percent per annum) for coupons, percent of face value for amortizations and offers
 */
@RegisterForReflection
public record BondCashFlowDto(
        String type,
        LocalDate paymentDate,
        LocalDate startDate,
        BigDecimal faceValue,
        BigDecimal amount,
        BigDecimal ratePercent
) {
}
