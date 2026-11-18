package team.anonyms.stockcalculator.parsingservice.entity;

import io.smallrye.common.constraint.NotNull;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Exchange rate of a currency to the Russian ruble as published by a source at a moment of time.
 * Rubles are never stored: their rate is always 1.
 */
@Entity
@Getter
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Builder
@Table(name = "currency_snapshots")
public class CurrencySnapshot {
    public static final String RUB = "RUB";

    public enum Source {
        /** MOEX indicative rate, fixed at the intermediate (14:00) and main (19:00) clearings */
        MOEX_INDICATIVE_RATE,
        /** Weighted average price of {@code <CURRENCY>RUB_TOM} on the MOEX currency market */
        MOEX_CETS_TOM
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    /**
     * ISO 4217 code, e.g. USD
     */
    @NotNull
    private String currency;

    /**
     * Rubles for one unit of {@link #currency}
     */
    @NotNull
    private BigDecimal rateToRub;

    @Enumerated(EnumType.STRING)
    @NotNull
    private Source source;

    /**
     * Moment the rate was set by the source
     */
    @NotNull
    private Instant relevantAt;

    @NotNull
    private Instant fetchedAt;
}
