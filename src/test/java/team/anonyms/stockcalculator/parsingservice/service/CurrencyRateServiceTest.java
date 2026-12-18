package team.anonyms.stockcalculator.parsingservice.service;

import org.junit.jupiter.api.Test;
import team.anonyms.stockcalculator.parsingservice.entity.CurrencySnapshot;
import team.anonyms.stockcalculator.parsingservice.exception.MarketDataUnavailableException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Reading of rates from the snapshot of the current window. Requests to MOEX and the database are not needed here: the
 * snapshot of the window is given by a function.
 */
class CurrencyRateServiceTest {
    private static final Duration SNAPSHOT_WAIT = Duration.ofMillis(300);
    private static final SnapshotWindow SNAPSHOT_WINDOW = new SnapshotWindow("Europe/Moscow");

    private final CurrencyRateService service = new CurrencyRateService(
            null,
            null,
            null,
            null,
            null,
            SNAPSHOT_WINDOW,
            SNAPSHOT_WAIT,
            Duration.ofMillis(10)
    );

    @Test
    void hasNoRateOfRuble() {
        assertTrue(service.getRateToRub(CurrencySnapshot.RUB).isEmpty());
    }

    @Test
    void takesRateFromSnapshotOfWindow() {
        CurrencySnapshot usd = rate("USD");

        assertSame(usd, service.awaitRate("USD", currency -> Optional.of(usd)));
    }

    @Test
    void waitsForSnapshotOfWindow() {
        CurrencySnapshot usd = rate("USD");
        AtomicInteger lookups = new AtomicInteger();

        CurrencySnapshot taken = service.awaitRate(
                "USD",
                currency -> lookups.incrementAndGet() < 3 ? Optional.empty() : Optional.of(usd)
        );

        assertSame(usd, taken);
        assertEquals(3, lookups.get());
    }

    @Test
    void failsIfSnapshotOfWindowIsNotTakenInTime() {
        long startedAt = System.nanoTime();

        MarketDataUnavailableException exception = assertThrows(
                MarketDataUnavailableException.class,
                () -> service.awaitRate("USD", currency -> Optional.empty())
        );

        assertTrue(exception.getMessage().startsWith("Rates of currencies are not snapshotted yet"));
        assertTrue(System.nanoTime() - startedAt >= SNAPSHOT_WAIT.toNanos());
    }

    @Test
    void failsAtOnceIfMoexHasNoRateOfCurrency() {
        service.markComplete(SNAPSHOT_WINDOW.dateOf(Instant.now()));
        AtomicInteger lookups = new AtomicInteger();

        MarketDataUnavailableException exception = assertThrows(
                MarketDataUnavailableException.class,
                () -> service.awaitRate("AZN", currency -> {
                    lookups.incrementAndGet();
                    return Optional.empty();
                })
        );

        assertEquals("MOEX publishes no rate to ruble; currency=AZN", exception.getMessage());
        assertEquals(1, lookups.get());
        assertTrue(service.isCurrentWindowComplete());
    }

    @Test
    void stopsWaitingWhenSnapshotOfWindowIsComplete() {
        AtomicInteger lookups = new AtomicInteger();

        MarketDataUnavailableException exception = assertThrows(
                MarketDataUnavailableException.class,
                () -> service.awaitRate("ZAR", currency -> {
                    // The snapshot completes during the second lookup, without a rate of the currency
                    if (lookups.incrementAndGet() == 2) {
                        service.markComplete(SNAPSHOT_WINDOW.dateOf(Instant.now()));
                    }
                    return Optional.empty();
                })
        );

        assertEquals("MOEX publishes no rate to ruble; currency=ZAR", exception.getMessage());
        assertEquals(3, lookups.get());
    }

    @Test
    void windowOfPreviousDayIsNotComplete() {
        service.markComplete(SNAPSHOT_WINDOW.dateOf(Instant.now()).minusDays(1));

        assertFalse(service.isCurrentWindowComplete());
    }

    private static CurrencySnapshot rate(String currency) {
        return CurrencySnapshot.builder()
                .currency(currency)
                .rateToRub(new BigDecimal("83.8289"))
                .source(CurrencySnapshot.Source.MOEX_CETS_TOM)
                .relevantAt(Instant.now())
                .fetchedAt(Instant.now())
                .build();
    }
}
