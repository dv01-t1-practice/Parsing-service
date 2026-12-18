package team.anonyms.stockcalculator.parsingservice.scheduling;

import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import team.anonyms.stockcalculator.parsingservice.service.CurrencyRateService;

/**
 * Snapshots the rates of all currencies at once when a day window starts: at 00:00 of
 * {@code parsing.snapshot-window-zone} (GMT+3). Calculations of the day take rates from this snapshot and never parse
 * MOEX themselves. The snapshot is also taken at startup, e.g. if the service was down at 00:00, and repeated while a
 * source of MOEX has not answered.
 */
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class CurrencySnapshotSchedulingTasks {
    private final CurrencyRateService currencyRateService;

    @Scheduled(
            identity = "currency-snapshots",
            cron = "${parsing.currency-snapshot-cron:0 0 0 * * ?}",
            timeZone = "${parsing.snapshot-window-zone:Europe/Moscow}",
            concurrentExecution = Scheduled.ConcurrentExecution.SKIP
    )
    void snapshotAllCurrencies() {
        snapshot();
    }

    /**
     * Runs right after startup, then every {@code parsing.currency-snapshot-retry-interval}; does nothing once the
     * snapshot of the current window is complete
     */
    @Scheduled(
            identity = "currency-snapshots-completion",
            every = "${parsing.currency-snapshot-retry-interval:1m}",
            concurrentExecution = Scheduled.ConcurrentExecution.SKIP
    )
    void completeSnapshotOfCurrentWindow() {
        if (!currencyRateService.isCurrentWindowComplete()) {
            snapshot();
        }
    }

    private void snapshot() {
        try {
            currencyRateService.snapshotAllCurrencies();
        } catch (RuntimeException e) {
            log.atError()
                    .setMessage("Currencies are not snapshotted, the snapshot is repeated in a minute")
                    .setCause(e)
                    .log();
        }
    }
}
