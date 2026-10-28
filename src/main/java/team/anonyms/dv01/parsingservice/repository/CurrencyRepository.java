package team.anonyms.dv01.parsingservice.repository;

import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import team.anonyms.dv01.parsingservice.entity.Currency;

@ApplicationScoped
public class CurrencyRepository implements PanacheRepositoryBase<Currency, Short> {
}
