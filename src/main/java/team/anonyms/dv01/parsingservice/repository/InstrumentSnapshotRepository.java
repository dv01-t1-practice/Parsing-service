package team.anonyms.dv01.parsingservice.repository;

import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import team.anonyms.dv01.parsingservice.entity.snapshot.InstrumentSnapshot;

import java.util.Optional;
import java.util.UUID;

@ApplicationScoped
public class InstrumentSnapshotRepository implements PanacheRepositoryBase<InstrumentSnapshot, UUID> {
    public Optional<InstrumentSnapshot> findByIsinOptional(String isin) {
        return find("isin", isin).singleResultOptional();
    }
}
