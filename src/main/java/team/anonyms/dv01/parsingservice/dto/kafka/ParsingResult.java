package team.anonyms.dv01.parsingservice.dto.kafka;

import team.anonyms.dv01.parsingservice.entity.snapshot.InstrumentDetails;

import java.math.BigDecimal;

public record ParsingResult(
        String isin,
        String instrumentType,
        String name,
        BigDecimal nominalPrice,
        BigDecimal cleanPrice,
        InstrumentDetails instrumentDetails
) {
}
