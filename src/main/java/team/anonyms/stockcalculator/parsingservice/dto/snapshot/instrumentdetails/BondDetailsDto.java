package team.anonyms.stockcalculator.parsingservice.dto.snapshot.instrumentdetails;

import io.quarkus.runtime.annotations.RegisterForReflection;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.CurrencyRateDto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Pure MOEX data of a bond; everything derived from it is calculated by the risk service.
 *
 * @param faceCurrency currency of face value, clean price and coupons, with its rate to ruble
 * @param settlementCurrency currency of accrued interest, with its rate to ruble. It differs from the face currency
 *                           e.g. for CNY bonds settled in rubles.
 * @param faceValue outstanding face value of one bond on the settle date
 * @param cleanPrice percent of face value
 * @param priceSource MOEX field the clean price was taken from
 * @param accruedInterest one bond, in settlement currency
 * @param effectiveYield percent, annual compounding; {@code null} if MOEX has not calculated it at the price
 * @param durationDays Macaulay duration, days; {@code null} if MOEX has not calculated it at the price
 * @param yieldDate date yield and duration are calculated to: maturity or the nearest offer
 * @param couponType NO_COUPON, FIXED or FLOATER (some future coupons are not known yet)
 * @param cashFlows payments after the settle date
 */
@RegisterForReflection
public record BondDetailsDto(
        LocalDate tradeDate,
        LocalDate settleDate,
        LocalDate maturityDate,
        LocalDate offerDate,
        CurrencyRateDto faceCurrency,
        CurrencyRateDto settlementCurrency,
        BigDecimal faceValue,
        BigDecimal initialFaceValue,
        Integer lotSize,
        BigDecimal cleanPrice,
        String priceSource,
        BigDecimal accruedInterest,
        BigDecimal effectiveYield,
        Integer durationDays,
        LocalDate yieldDate,
        String yieldDateType,
        String couponType,
        Integer couponFrequency,
        Integer couponPeriodDays,
        BigDecimal couponValue,
        BigDecimal couponPercent,
        LocalDate nextCouponDate,
        List<BondCashFlowDto> cashFlows
) implements InstrumentDetailsDto {
}
