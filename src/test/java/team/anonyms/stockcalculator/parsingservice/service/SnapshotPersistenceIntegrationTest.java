package team.anonyms.stockcalculator.parsingservice.service;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.CurrencySnapshotDto;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.instrumentdetails.BondDetailsDto;
import team.anonyms.stockcalculator.parsingservice.entity.CurrencySnapshot;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.BondSnapshot;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.InstrumentSnapshot;
import team.anonyms.stockcalculator.parsingservice.mapper.SnapshotMapper;
import team.anonyms.stockcalculator.parsingservice.repository.BondSnapshotRepository;
import team.anonyms.stockcalculator.parsingservice.repository.CurrencySnapshotRepository;
import team.anonyms.stockcalculator.parsingservice.repository.InstrumentSnapshotRepository;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexBondParser.ParsedBond;
import team.anonyms.stockcalculator.parsingservice.support.ParsingInfrastructure;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@QuarkusTest
@QuarkusTestResource(value = ParsingInfrastructure.class, restrictToAnnotatedClass = true)
class SnapshotPersistenceIntegrationTest {
    @Inject InstrumentSnapshotRepository instruments;
    @Inject BondSnapshotRepository bonds;
    @Inject CurrencySnapshotRepository currencies;
    @Inject SnapshotWindow window;
    @Inject SnapshotMapper mapper;
    @Inject SnapshotService reader;

    private final ParsingService market = mock();
    private final CurrencyRateService rates = mock();

    @Test
    void previousWindowRemainsReadableButIsNeverReusedForToday() {
        String code = "RU000A10DQB6";
        Instant start = window.startOf(Instant.now());
        when(market.parseBond(code)).thenReturn(
                bond(code, start.minusMillis(1), "RUB", "RUB", BigDecimal.TEN),
                bond(code, start, "RUB", "RUB", BigDecimal.ONE)
        );
        var service = service();

        var previous = service.getOrCreateSnapshot(code);
        assertTrue(reader.findSnapshotOfCurrentWindow(code).isEmpty());
        var current = service.getOrCreateSnapshot(code);

        assertNotEquals(previous.id(), current.id());
        assertEquals(previous.id(), reader.getSnapshotById(previous.id()).id());
        assertEquals(current.id(), service.getOrCreateSnapshot(code).id());
        assertEquals(current.id(), reader.findSnapshotOfCurrentWindow(code).orElseThrow().id());
        verify(market, times(2)).parseBond(code);
    }

    @Test
    void missingRequiredBondPriceRollsBackTheParentInstrument() {
        String code = "SU26238RMFS4";
        var invalid = bond(code, Instant.now(), "RUB", "RUB", null);
        when(market.parseBond(code)).thenReturn(invalid);
        var service = service();

        var failure = assertThrows(RuntimeException.class, () -> service.getOrCreateSnapshot(code));

        Throwable cause = failure;
        while (cause.getCause() != null && !(cause instanceof SQLException)) {
            cause = cause.getCause();
        }
        assertEquals("23502", assertInstanceOf(SQLException.class, cause).getSQLState());
        assertNotNull(invalid.instrumentSnapshot().getId());
        assertTrue(instruments.findLatest(code).isEmpty());
        assertTrue(bonds.findByIdOptional(invalid.instrumentSnapshot().getId()).isEmpty());
    }

    @Test
    void parallelSavesKeepIndependentCurrencyReferencesAndDeduplicateTheSameRate() throws Exception {
        var face = saveRate("CNY", "12.5");
        var settlement = saveRate("USD", "87.5");
        when(rates.getRateToRub("CNY")).thenReturn(Optional.of(face));
        when(rates.getRateToRub("USD")).thenReturn(Optional.of(settlement));
        String first = "SU26243RMFS4";
        String second = "RU000A102CK5";
        var barrier = new CyclicBarrier(2);
        when(market.parseBond(anyString())).thenAnswer(invocation -> {
            String code = invocation.getArgument(0);
            barrier.await(10, TimeUnit.SECONDS);
            return bond(code, Instant.now(), "CNY", first.equals(code) ? "USD" : "CNY", BigDecimal.TEN);
        });
        var service = service();

        try (var executor = Executors.newFixedThreadPool(2)) {
            var a = executor.submit(() -> service.getOrCreateSnapshot(first));
            var b = executor.submit(() -> service.getOrCreateSnapshot(second));
            var one = a.get(30, TimeUnit.SECONDS);
            var two = b.get(30, TimeUnit.SECONDS);

            var details = assertInstanceOf(BondDetailsDto.class, reader.getSnapshotById(one.id()).instrumentDetails());
            assertEquals(face.getId(), details.faceCurrency().currencySnapshotId());
            assertEquals(settlement.getId(), details.settlementCurrency().currencySnapshotId());
            assertEquals(List.of(face.getId(), settlement.getId()), reader.getCurrencySnapshotsBySnapshotId(one.id())
                    .stream().map(CurrencySnapshotDto::id).toList());
            assertEquals(List.of(face.getId()), reader.getCurrencySnapshotsBySnapshotId(two.id())
                    .stream().map(CurrencySnapshotDto::id).toList());
        }
    }

    private SnapshotService service() {
        return new SnapshotService(market, rates, instruments, bonds, currencies, mapper, window);
    }

    private CurrencySnapshot saveRate(String currency, String value) {
        Instant yesterday = window.startOf(Instant.now()).minusSeconds(1);
        var rate = CurrencySnapshot.builder().currency(currency).rateToRub(new BigDecimal(value))
                .source(CurrencySnapshot.Source.MOEX_INDICATIVE_RATE)
                .relevantAt(yesterday).fetchedAt(yesterday).build();
        QuarkusTransaction.requiringNew().run(() -> currencies.persist(rate));
        return rate;
    }

    private static ParsedBond bond(String code, Instant time, String face, String settlement, BigDecimal price) {
        var instrument = InstrumentSnapshot.builder().type(InstrumentSnapshot.InstrumentType.BOND)
                .isin(code).secId(code).boardId("TQOB").shortName(code).name(code).source("MOEX")
                .fetchedAt(time).build();
        var details = BondSnapshot.builder().instrumentSnapshot(instrument)
                .settleDate(LocalDate.of(2026, 11, 17)).faceCurrency(face).settlementCurrency(settlement)
                .faceValue(BigDecimal.valueOf(1000)).lotSize(1).cleanPrice(price)
                .priceSource(BondSnapshot.PriceSource.CLOSE).accruedInterest(BigDecimal.ZERO)
                .couponType(BondSnapshot.CouponType.NO_COUPON).build();
        return new ParsedBond(instrument, details);
    }
}
