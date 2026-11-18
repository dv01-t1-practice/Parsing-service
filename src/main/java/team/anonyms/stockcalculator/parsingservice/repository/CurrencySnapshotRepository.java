package team.anonyms.stockcalculator.parsingservice.repository;

import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import team.anonyms.stockcalculator.parsingservice.entity.CurrencySnapshot;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@ApplicationScoped
public class CurrencySnapshotRepository implements PanacheRepositoryBase<CurrencySnapshot, UUID> {
    public Optional<CurrencySnapshot> findLatestFetchedAfter(String currency, Instant fetchedAfter) {
        return find(
                "currency = ?1 and fetchedAt >= ?2",
                Sort.descending("fetchedAt"),
                currency,
                fetchedAfter
        ).firstResultOptional();
    }

    public Optional<CurrencySnapshot> findBySourceRate(
            String currency,
            CurrencySnapshot.Source source,
            Instant relevantAt
    ) {
        return find(
                "currency = ?1 and source = ?2 and relevantAt = ?3",
                currency,
                source,
                relevantAt
        ).firstResultOptional();
    }
}
