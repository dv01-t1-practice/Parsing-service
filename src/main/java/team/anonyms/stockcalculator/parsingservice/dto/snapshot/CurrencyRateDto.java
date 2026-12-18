package team.anonyms.stockcalculator.parsingservice.dto.snapshot;

import io.quarkus.runtime.annotations.RegisterForReflection;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Rate of a currency to ruble. For RUB the rate is 1 and there is no currency snapshot behind it.
 *
 * @param rateToRub rubles for one unit of the currency
 * @param currencySnapshotId {@code null} for RUB
 * @param source {@code null} for RUB
 * @param relevantAt {@code null} for RUB
 */
@RegisterForReflection
public record CurrencyRateDto(
        String currency,
        BigDecimal rateToRub,
        UUID currencySnapshotId,
        String source,
        Instant relevantAt
) {
}
