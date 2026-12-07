package team.anonyms.stockcalculator.parsingservice.repository;

import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import team.anonyms.stockcalculator.parsingservice.entity.CurrencySnapshot;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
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

    /**
     * @return codes of currencies with a snapshot taken since the moment, sorted
     */
    public Set<String> findCurrenciesFetchedAfter(Instant fetchedAfter) {
        return new TreeSet<>(getEntityManager()
                .createQuery(
                        "select distinct c.currency from CurrencySnapshot c where c.fetchedAt >= :fetchedAfter",
                        String.class
                )
                .setParameter("fetchedAfter", fetchedAfter)
                .getResultList());
    }

    /**
     * @param currency {@code null} for every currency
     * @return snapshots taken in {@code [from, to)}, ordered by currency, the latest first
     */
    public List<CurrencySnapshot> findAllFetchedBetween(Instant from, Instant to, String currency) {
        Sort sort = Sort.ascending("currency").and("fetchedAt", Sort.Direction.Descending);

        return currency == null
                ? find("fetchedAt >= ?1 and fetchedAt < ?2", sort, from, to).list()
                : find("fetchedAt >= ?1 and fetchedAt < ?2 and currency = ?3", sort, from, to, currency).list();
    }
}
