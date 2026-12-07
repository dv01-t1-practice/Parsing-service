package team.anonyms.stockcalculator.parsingservice.controller;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jboss.resteasy.reactive.ResponseStatus;
import org.jboss.resteasy.reactive.RestPath;
import org.jboss.resteasy.reactive.RestQuery;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.CurrencySnapshotDto;
import team.anonyms.stockcalculator.parsingservice.service.SnapshotService;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Slf4j
@RequiredArgsConstructor
@Path("/snapshot/currency")
@Produces(MediaType.APPLICATION_JSON)
public class CurrencySnapshotController {
    private final SnapshotService snapshotService;

    /**
     * Returns snapshots of exchange rates taken in a day window: from 00:00 till 24:00 GMT+3. Rates of all currencies
     * are snapshotted at 00:00; a rate is snapshotted later in the day if a calculation needs it before.
     *
     * @param date day of the window, yyyy-MM-dd; today if absent
     * @param currency ISO 4217 code, e.g. USD; every currency if absent
     */
    @GET
    @ResponseStatus(200)
    public List<CurrencySnapshotDto> getCurrencySnapshotsByDate(
            @RestQuery LocalDate date,
            @RestQuery String currency
    ) {
        log.atInfo()
                .setMessage("API endpoint is called")
                .addKeyValue("API endpoint", "GET /snapshot/currency?date=&currency=")
                .addKeyValue("date", date)
                .addKeyValue("currency", currency)
                .log();

        return snapshotService.getCurrencySnapshotsByDate(date, currency);
    }

    /**
     * Returns a snapshot of an exchange rate, e.g. by {@code currencySnapshotId} of a rate of an instrument snapshot
     */
    @GET
    @Path("/{currencySnapshotId}")
    @ResponseStatus(200)
    public CurrencySnapshotDto getCurrencySnapshotById(@RestPath UUID currencySnapshotId) {
        log.atInfo()
                .setMessage("API endpoint is called")
                .addKeyValue("API endpoint", "GET /snapshot/currency/{currencySnapshotId}")
                .addKeyValue("currencySnapshotId", currencySnapshotId)
                .log();

        return snapshotService.getCurrencySnapshotById(currencySnapshotId);
    }
}
