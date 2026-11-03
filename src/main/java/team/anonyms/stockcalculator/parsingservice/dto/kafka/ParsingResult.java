package team.anonyms.stockcalculator.parsingservice.dto.kafka;

import io.quarkus.runtime.annotations.RegisterForReflection;
import team.anonyms.stockcalculator.parsingservice.dto.kafka.instrumentdetails.InstrumentDetailsDto;

import java.math.BigDecimal;
import java.util.UUID;

@RegisterForReflection
public record ParsingResult(
        UUID scenarioId,
        String riskMetric,
        String isin,
        String instrumentType,
        String name,
        BigDecimal nominalPrice,
        BigDecimal cleanPrice,
        InstrumentDetailsDto instrumentDetails
) {
}
