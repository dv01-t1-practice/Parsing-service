package team.anonyms.stockcalculator.parsingservice.dto.kafka;

import io.quarkus.runtime.annotations.RegisterForReflection;

import java.util.UUID;

@RegisterForReflection
public record ParsingRequest(
        UUID scenarioId,
        String riskMetric,
        String isin
) {
}
