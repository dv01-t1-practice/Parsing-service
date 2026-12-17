package team.anonyms.stockcalculator.parsingservice.dto.instrument;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * Bond found on MOEX by its ISIN, without its market data
 *
 * @param isin ISIN of the bond as MOEX has it, e.g. RU000A1038V6 when a MOEX code of OFZ is looked up
 * @param secId MOEX security code, e.g. SU26238RMFS4
 */
@RegisterForReflection
public record InstrumentDto(
        String isin,
        String secId,
        String shortName,
        String name
) {
}
