package team.anonyms.stockcalculator.parsingservice.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SnapshotWindowTest {
    private static final LocalDate DAY = LocalDate.parse("2026-12-07");
    /**
     * 2026-12-07 00:00 GMT+3
     */
    private static final Instant DAY_START = Instant.parse("2026-12-06T21:00:00Z");
    private static final Instant NEXT_DAY_START = Instant.parse("2026-12-07T21:00:00Z");

    private final SnapshotWindow snapshotWindow = new SnapshotWindow("Europe/Moscow");

    @Test
    void windowIsDayOfMoscow() {
        assertEquals(DAY_START, snapshotWindow.startOf(DAY));
        assertEquals(NEXT_DAY_START, snapshotWindow.endOf(DAY));
    }

    @Test
    void windowIsFixedNotFloating() {
        // A snapshot taken at 00:00 and at 23:59:59 belongs to the same window...
        assertEquals(DAY, snapshotWindow.dateOf(DAY_START));
        assertEquals(DAY, snapshotWindow.dateOf(NEXT_DAY_START.minusMillis(1)));
        assertEquals(DAY_START, snapshotWindow.startOf(NEXT_DAY_START.minusMillis(1)));

        // ...and one taken a minute before midnight does not belong to the next window
        assertEquals(DAY.minusDays(1), snapshotWindow.dateOf(DAY_START.minusSeconds(60)));
        assertEquals(DAY.plusDays(1), snapshotWindow.dateOf(NEXT_DAY_START));
        assertEquals(NEXT_DAY_START, snapshotWindow.startOf(NEXT_DAY_START.plusSeconds(60)));
    }
}
