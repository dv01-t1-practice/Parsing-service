package team.anonyms.stockcalculator.parsingservice.controller;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jboss.resteasy.reactive.ResponseStatus;
import org.jboss.resteasy.reactive.RestPath;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.InstrumentSnapshotDto;
import team.anonyms.stockcalculator.parsingservice.service.SnapshotService;

import java.util.UUID;

@Slf4j
@RequiredArgsConstructor
@Path("/snapshot")
@Produces(MediaType.APPLICATION_JSON)
public class SnapshotController {
    private final SnapshotService snapshotService;

    /**
     * Returns the market data a risk metric was calculated from:
     * risk calculation results of the risk service reference snapshots by {@code instrumentSnapshotId}.
     */
    @GET
    @Path("/{snapshotId}")
    @ResponseStatus(200)
    public InstrumentSnapshotDto getSnapshotById(@RestPath UUID snapshotId) {
        log.atInfo()
                .setMessage("API endpoint is called")
                .addKeyValue("API endpoint", "GET /snapshot/{snapshotId}")
                .addKeyValue("snapshotId", snapshotId)
                .log();

        return snapshotService.getSnapshotById(snapshotId);
    }
}
