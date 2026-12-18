package team.anonyms.stockcalculator.parsingservice.dto.snapshot;

import io.quarkus.runtime.annotations.RegisterForReflection;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.instrumentdetails.InstrumentDetailsDto;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.InstrumentSnapshot;

import java.time.Instant;
import java.util.UUID;

/**
 * @param instrumentDetails type-specific data, e.g. {@link team.anonyms.stockcalculator.parsingservice.dto.snapshot.instrumentdetails.BondDetailsDto}
 *                          for {@code BOND}
 */
@RegisterForReflection
public record InstrumentSnapshotDto(
        UUID id,
        InstrumentSnapshot.InstrumentType instrumentType,
        String isin,
        String secId,
        String boardId,
        String shortName,
        String name,
        String source,
        Instant fetchedAt,
        InstrumentDetailsDto instrumentDetails
) {
}
