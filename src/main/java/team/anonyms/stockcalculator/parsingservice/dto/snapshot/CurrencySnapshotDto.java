package team.anonyms.stockcalculator.parsingservice.dto.snapshot;

import io.quarkus.runtime.annotations.RegisterForReflection;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Rate of a currency to ruble taken from MOEX
 *
 * @param rateToRub rubles for one unit of the currency
 * @param source MOEX_INDICATIVE_RATE, MOEX_CETS_TOM, MOEX_CETS_TOD or MOEX_NEGOTIATED_DEALS
 * @param relevantAt when MOEX set the rate, e.g. at a clearing of the previous day for a snapshot taken at 00:00
 * @param fetchedAt when the rate was taken from MOEX: the snapshot is used in the day window of this moment
 */
@RegisterForReflection
public record CurrencySnapshotDto(
        UUID id,
        String currency,
        BigDecimal rateToRub,
        String source,
        Instant relevantAt,
        Instant fetchedAt
) {
}
