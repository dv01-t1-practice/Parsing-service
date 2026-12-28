package team.anonyms.stockcalculator.parsingservice.mapper;

import org.junit.jupiter.api.Test;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.CurrencyRateDto;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.instrumentdetails.BondDetailsDto;
import team.anonyms.stockcalculator.parsingservice.entity.CurrencySnapshot;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.BondCashFlow;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.BondSnapshot;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.InstrumentSnapshot;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SnapshotMapperTest {
    private final SnapshotMapper mapper = new SnapshotMapper();

    @Test
    void preservesExchangeRateProvenanceAndOrdersPaymentsByDateThenType() {
        var rate = CurrencySnapshot.builder().id(UUID.randomUUID()).currency("CNY")
                .source(CurrencySnapshot.Source.MOEX_CETS_TOM).rateToRub(new BigDecimal("11.25"))
                .relevantAt(Instant.parse("2026-10-12T10:00:00Z")).build();
        var bond = bondWithFaceRate(rate);
        LocalDate maturity = LocalDate.of(2028, 1, 10);
        bond.addCashFlow(payment(maturity, BondCashFlow.Type.AMORTIZATION));
        bond.addCashFlow(payment(maturity, BondCashFlow.Type.COUPON));
        bond.addCashFlow(payment(maturity.minusMonths(6), BondCashFlow.Type.COUPON));

        var dto = mapper.bondSnapshotToDto(bond);
        var details = assertInstanceOf(BondDetailsDto.class, dto.instrumentDetails());

        assertEquals(bond.getInstrumentSnapshot().getId(), dto.id());
        assertEquals(new CurrencyRateDto("CNY", rate.getRateToRub(), rate.getId(), "MOEX_CETS_TOM",
                rate.getRelevantAt()), details.faceCurrency());
        assertEquals(new CurrencyRateDto("RUB", BigDecimal.ONE, null, null, null), details.settlementCurrency());
        assertEquals(3, details.cashFlows().size());
        assertEquals(maturity.minusMonths(6), details.cashFlows().getFirst().paymentDate());
        assertEquals("COUPON", details.cashFlows().get(1).type());
        assertEquals("AMORTIZATION", details.cashFlows().getLast().type());
    }

    @Test
    void distinguishesMarketTimeFromTheTimeTheRateWasFetched() {
        Instant market = Instant.parse("2026-10-12T10:00:00Z");
        Instant fetched = market.plusSeconds(1800);
        var rate = CurrencySnapshot.builder().id(UUID.randomUUID()).currency("USD")
                .source(CurrencySnapshot.Source.MOEX_INDICATIVE_RATE).rateToRub(new BigDecimal("90.25"))
                .relevantAt(market).fetchedAt(fetched).build();

        var dto = mapper.currencySnapshotToDto(rate);

        assertEquals(rate.getId(), dto.id());
        assertEquals("USD", dto.currency());
        assertEquals(new BigDecimal("90.25"), dto.rateToRub());
        assertEquals("MOEX_INDICATIVE_RATE", dto.source());
        assertEquals(market, dto.relevantAt());
        assertEquals(fetched, dto.fetchedAt());
    }

    @Test
    void cannotSubstituteOneRubleForAnUnknownForeignExchangeRate() {
        var bond = bondWithFaceRate(null);

        var error = assertThrows(IllegalStateException.class, () -> mapper.bondSnapshotToDto(bond));

        assertTrue(error.getMessage().contains("CNY"));
    }

    private static BondSnapshot bondWithFaceRate(CurrencySnapshot rate) {
        var instrument = InstrumentSnapshot.builder().id(UUID.randomUUID())
                .type(InstrumentSnapshot.InstrumentType.BOND).build();
        return BondSnapshot.builder().instrumentSnapshot(instrument)
                .faceCurrency("CNY").faceCurrencySnapshot(rate).settlementCurrency("RUB")
                .priceSource(BondSnapshot.PriceSource.CLOSE).couponType(BondSnapshot.CouponType.FIXED).build();
    }

    private static BondCashFlow payment(LocalDate date, BondCashFlow.Type type) {
        return BondCashFlow.builder().paymentDate(date).type(type).build();
    }
}
