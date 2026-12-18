package team.anonyms.stockcalculator.parsingservice.entity.snapshot;

import io.smallrye.common.constraint.NotNull;
import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

/**
 * Immutable point-in-time copy of the common data of an instrument. Type-specific data is stored
 * in an {@link InstrumentDetails} entity sharing the same ID, e.g. {@link BondSnapshot}.
 */
@Entity
@Getter
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Builder
@Table(name = "instrument_snapshots")
public class InstrumentSnapshot {
    public enum InstrumentType {
        BOND
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Enumerated(EnumType.STRING)
    @NotNull
    private InstrumentType type;

    @NotNull
    private String isin;

    /**
     * MOEX security code, e.g. SU26238RMFS4. For most corporate bonds it is equal to ISIN.
     */
    @NotNull
    private String secId;

    /**
     * MOEX board the data was taken from, e.g. TQOB
     */
    @NotNull
    private String boardId;

    @NotNull
    private String shortName;

    @NotNull
    private String name;

    @NotNull
    private String source;

    @NotNull
    private Instant fetchedAt;
}
