package team.anonyms.stockcalculator.parsingservice.service;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Day windows snapshots are reused in: from 00:00 till 24:00 of {@code parsing.snapshot-window-zone} (GMT+3).
 * Windows are fixed, not floating: a snapshot taken at 23:59 is not reused at 00:01 of the next day.
 */
@ApplicationScoped
public class SnapshotWindow {
    private final ZoneId zone;

    @Inject
    public SnapshotWindow(
            @ConfigProperty(name = "parsing.snapshot-window-zone", defaultValue = "Europe/Moscow") String zone
    ) {
        this.zone = ZoneId.of(zone);
    }

    /**
     * @return day of the window the moment belongs to, e.g. 2026-12-07 for 2026-12-06T21:00:00Z
     */
    public LocalDate dateOf(Instant moment) {
        return LocalDate.ofInstant(moment, zone);
    }

    /**
     * @return 00:00 of the day the moment belongs to: snapshots taken since then are warm
     */
    public Instant startOf(Instant moment) {
        return startOf(dateOf(moment));
    }

    /**
     * @return 00:00 of the day
     */
    public Instant startOf(LocalDate date) {
        return date.atStartOfDay(zone).toInstant();
    }

    /**
     * @return 00:00 of the next day: the window of the day ends then, exclusive
     */
    public Instant endOf(LocalDate date) {
        return startOf(date.plusDays(1));
    }
}
