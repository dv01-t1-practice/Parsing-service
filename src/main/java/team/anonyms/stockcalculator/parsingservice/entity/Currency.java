package team.anonyms.stockcalculator.parsingservice.entity;

import io.smallrye.common.constraint.NotNull;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;

@Entity
@Getter
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Builder
@Table(name = "currencies")
public class Currency {
    public enum CurrencyType {
        RUB,
        BYN,
        CNY,
        USD,
        EUR,
        GBP
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Short id;

    @Enumerated(EnumType.STRING)
    @NotNull
    private CurrencyType currency;

    @Setter
    @NotNull
    private BigDecimal priceInRubles;

}
