package team.anonyms.dv01.parsingservice.repository;

import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import team.anonyms.dv01.parsingservice.entity.Currency;

import java.util.Optional;

@ApplicationScoped
public class CurrencyRepository implements PanacheRepositoryBase<Currency, Short> {
    public Optional<Currency> findByName(String name) {
        return find("currency", Currency.CurrencyType.valueOf(name)).firstResultOptional();
    }
}
