package team.anonyms.stockcalculator.parsingservice.dto.kafka;

import io.quarkus.runtime.annotations.RegisterForReflection;

import java.util.UUID;

/**
 * Request of the risk service to take a snapshot of an instrument.
 * {@code scenarioId} and {@code hypotheticalTradeId} are only returned back in {@link ParsingResult}.
 */
@RegisterForReflection
public record ParsingRequest(
        UUID scenarioId,
        UUID hypotheticalTradeId,
        String isin
) {
}
