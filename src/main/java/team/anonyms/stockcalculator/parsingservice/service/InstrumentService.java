package team.anonyms.stockcalculator.parsingservice.service;

import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.slf4j.Slf4j;
import team.anonyms.stockcalculator.parsingservice.dto.instrument.InstrumentDto;
import team.anonyms.stockcalculator.parsingservice.exception.InstrumentNotFoundException;
import team.anonyms.stockcalculator.parsingservice.exception.InvalidInputException;
import team.anonyms.stockcalculator.parsingservice.exception.MarketDataUnavailableException;
import team.anonyms.stockcalculator.parsingservice.exception.UnsupportedInstrumentException;
import team.anonyms.stockcalculator.parsingservice.repository.InstrumentSnapshotRepository;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexBondParser;
import team.anonyms.stockcalculator.parsingservice.validation.Isin;

import java.util.Optional;

/**
 * Tells whether MOEX has a bond with an ISIN, e.g. before a hypothetical trade is created with it, so a user learns at
 * once that the ISIN is wrong instead of when the trade is calculated
 */
@Slf4j
@ApplicationScoped
public class InstrumentService {
    static final String ENTER_ISIN = "Please, enter the ISIN of a bond: 12 characters, e.g. " + Isin.EXAMPLE;

    private final ParsingService parsingService;
    private final InstrumentSnapshotRepository instrumentSnapshotRepository;

    public InstrumentService(
            ParsingService parsingService,
            InstrumentSnapshotRepository instrumentSnapshotRepository
    ) {
        this.parsingService = parsingService;
        this.instrumentSnapshotRepository = instrumentSnapshotRepository;
    }

    /**
     * A bond with a snapshot of any day is answered from the database. Otherwise MOEX is asked without parsing the
     * market data of the bond, and nothing is saved.
     *
     * @param isin ISIN, in any case and with spaces around
     * @throws InvalidInputException if the ISIN is not valid, e.g. has a typo: MOEX is not asked
     * @throws InstrumentNotFoundException if MOEX has no instrument with the ISIN
     * @throws UnsupportedInstrumentException if the instrument is not a bond
     * @throws MarketDataUnavailableException if MOEX does not answer
     */
    public InstrumentDto findBond(String isin) {
        String code = Isin.normalize(isin);
        Isin.findProblem(code).ifPresent(problem -> {
            throw new InvalidInputException(problem, ENTER_ISIN);
        });

        Optional<InstrumentDto> snapshotted = findSnapshotted(code);
        if (snapshotted.isPresent()) {
            return snapshotted.get();
        }

        MoexBondParser.IssSecurity security = parsingService.findBond(code);

        return new InstrumentDto(security.isin(), security.secId(), security.shortName(), security.name());
    }

    /**
     * @return empty also if the database fails: MOEX is asked then
     */
    Optional<InstrumentDto> findSnapshotted(String code) {
        try {
            return QuarkusTransaction.requiringNew().call(() -> instrumentSnapshotRepository.findLatest(code).map(
                    snapshot -> new InstrumentDto(
                            snapshot.getIsin(),
                            snapshot.getSecId(),
                            snapshot.getShortName(),
                            snapshot.getName()
                    )
            ));
        } catch (RuntimeException e) {
            log.atWarn()
                    .setMessage("Snapshots cannot be looked up, MOEX is asked")
                    .addKeyValue("isin", code)
                    .addKeyValue("error", e.getMessage())
                    .log();

            return Optional.empty();
        }
    }
}
