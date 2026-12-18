package team.anonyms.stockcalculator.parsingservice.controller;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jboss.resteasy.reactive.ResponseStatus;
import org.jboss.resteasy.reactive.RestPath;
import team.anonyms.stockcalculator.parsingservice.dto.instrument.InstrumentDto;
import team.anonyms.stockcalculator.parsingservice.service.InstrumentService;

@Slf4j
@RequiredArgsConstructor
@Path("/instrument")
@Produces(MediaType.APPLICATION_JSON)
public class InstrumentController {
    private final InstrumentService instrumentService;

    /**
     * Checks a bond before a hypothetical trade is created with it. Answers 400 if the ISIN is not valid, e.g. has
     * a typo; 404 if MOEX has no instrument with it; 422 if the instrument is not a bond; 503 if MOEX does not answer.
     * Market data of the bond is not parsed.
     */
    @GET
    @Path("/{isin}")
    @ResponseStatus(200)
    public InstrumentDto getBondByIsin(@RestPath String isin) {
        log.atInfo()
                .setMessage("API endpoint is called")
                .addKeyValue("API endpoint", "GET /instrument/{isin}")
                .addKeyValue("isin", isin)
                .log();

        return instrumentService.findBond(isin);
    }
}
