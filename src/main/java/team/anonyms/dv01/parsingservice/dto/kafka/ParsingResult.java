package team.anonyms.dv01.parsingservice.dto.kafka;

import team.anonyms.dv01.parsingservice.entity.snapshot.InstrumentDetails;

import java.math.BigDecimal;
import java.util.UUID;

public record ParsingResult(
        UUID scenarioId,
        String riskMetric,
        String isin,
        String instrumentType,
        String name,
        BigDecimal nominalPrice,
        BigDecimal cleanPrice,
        InstrumentDetails instrumentDetails
) {
}
