package team.anonyms.stockcalculator.parsingservice.repository;

import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.BondSnapshot;

import java.util.UUID;

@ApplicationScoped
public class BondSnapshotRepository implements PanacheRepositoryBase<BondSnapshot, UUID> {
}
