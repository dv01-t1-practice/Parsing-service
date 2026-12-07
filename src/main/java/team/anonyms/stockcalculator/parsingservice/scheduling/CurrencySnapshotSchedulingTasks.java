package team.anonyms.stockcalculator.parsingservice.scheduling;

import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import team.anonyms.stockcalculator.parsingservice.service.CurrencyRateService;

/**
 * Snapshots rates of all currencies when a day window starts: at 00:00 of {@code parsing.snapshot-window-zone}
 * (GMT+3). Calculations of the day take rates from these snapshots instead of parsing MOEX.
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
        try {
            currencyRateService.snapshotAllCurrencies();
        } catch (RuntimeException e) {
            log.atError()
                    .setMessage("Currencies are not snapshotted, their rates are parsed when calculations need them")
                    .setCause(e)
                    .log();
        }
    }
}
