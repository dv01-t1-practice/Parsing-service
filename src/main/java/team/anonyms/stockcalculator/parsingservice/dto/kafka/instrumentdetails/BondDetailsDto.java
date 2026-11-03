package team.anonyms.stockcalculator.parsingservice.dto.kafka.instrumentdetails;

import io.quarkus.runtime.annotations.RegisterForReflection;

import java.math.BigDecimal;

@RegisterForReflection
public record BondDetailsDto(
        String couponType,
        String paymentPeriod,
        BigDecimal couponIncomePerPeriod,
        BigDecimal accruedCouponIncome,
        BigDecimal modifiedDuration,
        BigDecimal convexity
) implements InstrumentDetailsDto {
}
