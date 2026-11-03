package team.anonyms.stockcalculator.parsingservice.dto;

import team.anonyms.stockcalculator.parsingservice.entity.snapshot.InstrumentDetails;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.InstrumentSnapshot;

import java.util.UUID;

public record InstrumentData(
        InstrumentSnapshot instrumentSnapshot,
        InstrumentDetails instrumentDetails,
        UUID scenarioId,
        String riskMetric
) {
}
