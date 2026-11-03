package team.anonyms.stockcalculator.parsingservice.entity.snapshot;

import io.smallrye.common.constraint.NotNull;
import jakarta.persistence.*;
import lombok.*;
import team.anonyms.stockcalculator.parsingservice.entity.Currency;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Builder
@Table(name = "instrument_snapshots")
public class InstrumentSnapshot {
    public enum InstrumentType {
        BOND
    }

    @Setter(AccessLevel.NONE)
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Setter(AccessLevel.NONE)
    @Enumerated(EnumType.STRING)
    @NotNull
    private InstrumentType type;

    @Setter(AccessLevel.NONE)
    @NotNull
    private String isin;

    @Setter(AccessLevel.NONE)
    @NotNull
    private String name;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @NotNull
    private Currency currency;

    @NotNull
    private BigDecimal nominalPrice;

    @NotNull
    private BigDecimal cleanPrice;

    @NotNull
    private String source;

    @NotNull
    private Instant fetchedAt;
}
