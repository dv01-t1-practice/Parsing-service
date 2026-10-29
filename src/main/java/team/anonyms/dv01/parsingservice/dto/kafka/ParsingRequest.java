package team.anonyms.dv01.parsingservice.dto.kafka;

import java.util.UUID;

public record ParsingRequest(
        UUID scenarioId,
        String riskMetric,
        String isin
) {
}
