package team.anonyms.stockcalculator.parsingservice.repository;

import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.InstrumentSnapshot;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@ApplicationScoped
public class InstrumentSnapshotRepository implements PanacheRepositoryBase<InstrumentSnapshot, UUID> {
    /**
     * @param code ISIN or MOEX security code
     */
    public Optional<InstrumentSnapshot> findLatestFetchedAfter(String code, Instant fetchedAfter) {
        return find(
                "(isin = ?1 or secId = ?1) and fetchedAt >= ?2",
                Sort.descending("fetchedAt"),
                code,
                fetchedAfter
        ).firstResultOptional();
    }

    /**
     * @param code ISIN or MOEX security code
     * @return the latest snapshot of the instrument, of any day window
     */
    public Optional<InstrumentSnapshot> findLatest(String code) {
        return find("isin = ?1 or secId = ?1", Sort.descending("fetchedAt"), code).firstResultOptional();
    }
}
