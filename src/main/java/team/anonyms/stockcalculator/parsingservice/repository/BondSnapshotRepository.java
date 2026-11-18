package team.anonyms.stockcalculator.parsingservice.repository;

import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.BondSnapshot;

import java.util.Optional;
import java.util.UUID;

@ApplicationScoped
public class BondSnapshotRepository implements PanacheRepositoryBase<BondSnapshot, UUID> {
    /**
     * Loads a bond snapshot together with everything needed to show it, in one query
     */
    public Optional<BondSnapshot> findWithDetailsById(UUID instrumentSnapshotId) {
        return find(
                "select distinct b from BondSnapshot b " +
                        "join fetch b.instrumentSnapshot " +
                        "left join fetch b.faceCurrencySnapshot " +
                        "left join fetch b.settlementCurrencySnapshot " +
                        "left join fetch b.cashFlows " +
                        "where b.instrumentSnapshotId = ?1",
                instrumentSnapshotId
        ).firstResultOptional();
    }
}
