package team.anonyms.dv01.parsingservice.dto;

import team.anonyms.dv01.parsingservice.entity.snapshot.InstrumentDetails;
import team.anonyms.dv01.parsingservice.entity.snapshot.InstrumentSnapshot;

import java.util.UUID;

public record InstrumentData(
        InstrumentSnapshot instrumentSnapshot,
        InstrumentDetails instrumentDetails,
        UUID scenarioId,
        String riskMetric
) {
}
