package team.anonyms.stockcalculator.parsingservice.service;

import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityNotFoundException;
import jakarta.transaction.Transactional;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.InstrumentSnapshotDto;
import team.anonyms.stockcalculator.parsingservice.entity.CurrencySnapshot;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.BondSnapshot;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.InstrumentSnapshot;
import team.anonyms.stockcalculator.parsingservice.mapper.SnapshotMapper;
import team.anonyms.stockcalculator.parsingservice.repository.BondSnapshotRepository;
import team.anonyms.stockcalculator.parsingservice.repository.CurrencySnapshotRepository;
import team.anonyms.stockcalculator.parsingservice.repository.InstrumentSnapshotRepository;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexBondParser;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Snapshots are immutable. A snapshot taken less than {@code parsing.instrument-snapshot-ttl} ago is reused
 * (MOEX ISS data for anonymous clients is delayed by 15 minutes anyway), otherwise a new one is parsed.
 * <p>
 * Requests to MOEX are made outside transactions, so a slow response never holds a database connection.
 */
@Slf4j
@ApplicationScoped
public class SnapshotService {
    private final ParsingService parsingService;
    private final CurrencyRateService currencyRateService;
    private final InstrumentSnapshotRepository instrumentSnapshotRepository;
    private final BondSnapshotRepository bondSnapshotRepository;
    private final CurrencySnapshotRepository currencySnapshotRepository;
    private final SnapshotMapper snapshotMapper;
    private final Duration instrumentSnapshotTtl;

    public SnapshotService(
            ParsingService parsingService,
            CurrencyRateService currencyRateService,
            InstrumentSnapshotRepository instrumentSnapshotRepository,
            BondSnapshotRepository bondSnapshotRepository,
            CurrencySnapshotRepository currencySnapshotRepository,
            SnapshotMapper snapshotMapper,
            @ConfigProperty(name = "parsing.instrument-snapshot-ttl", defaultValue = "PT15M")
            Duration instrumentSnapshotTtl
    ) {
        this.parsingService = parsingService;
        this.currencyRateService = currencyRateService;
        this.instrumentSnapshotRepository = instrumentSnapshotRepository;
        this.bondSnapshotRepository = bondSnapshotRepository;
        this.currencySnapshotRepository = currencySnapshotRepository;
        this.snapshotMapper = snapshotMapper;
        this.instrumentSnapshotTtl = instrumentSnapshotTtl;
    }

    /**
     * @param isin ISIN or MOEX security code
     */
    public InstrumentSnapshotDto getOrCreateSnapshot(String isin) {
        String code = isin.trim().toUpperCase(Locale.ROOT);

        Optional<InstrumentSnapshotDto> recentSnapshot = QuarkusTransaction.requiringNew().call(
                () -> instrumentSnapshotRepository
                        .findLatestFetchedAfter(code, Instant.now().minus(instrumentSnapshotTtl))
                        .map(this::toDto)
        );
        if (recentSnapshot.isPresent()) {
            log.atInfo()
                    .setMessage("Recent snapshot is reused")
                    .addKeyValue("isin", code)
                    .addKeyValue("snapshotId", recentSnapshot.get().id())
                    .addKeyValue("fetchedAt", recentSnapshot.get().fetchedAt())
                    .log();

            return recentSnapshot.get();
        }

        MoexBondParser.ParsedBond parsedBond = parsingService.parseBond(code);
        BondSnapshot bondSnapshot = parsedBond.bondSnapshot();

        Optional<CurrencySnapshot> faceCurrencyRate = currencyRateService.getRateToRub(
                bondSnapshot.getFaceCurrency()
        );
        Optional<CurrencySnapshot> settlementCurrencyRate =
                bondSnapshot.getSettlementCurrency().equals(bondSnapshot.getFaceCurrency())
                        ? faceCurrencyRate
                        : currencyRateService.getRateToRub(bondSnapshot.getSettlementCurrency());

        return QuarkusTransaction.requiringNew().call(() -> {
            bondSnapshot.setFaceCurrencySnapshot(managed(faceCurrencyRate));
            bondSnapshot.setSettlementCurrencySnapshot(managed(settlementCurrencyRate));

            instrumentSnapshotRepository.persist(parsedBond.instrumentSnapshot());
            bondSnapshotRepository.persist(bondSnapshot);

            log.atInfo()
                    .setMessage("Snapshot is saved")
                    .addKeyValue("isin", parsedBond.instrumentSnapshot().getIsin())
                    .addKeyValue("snapshotId", parsedBond.instrumentSnapshot().getId())
                    .log();

            return snapshotMapper.bondSnapshotToDto(bondSnapshot);
        });
    }

    /**
     * @throws EntityNotFoundException if there is no snapshot with the ID
     */
    @Transactional
    public InstrumentSnapshotDto getSnapshotById(UUID snapshotId) {
        return instrumentSnapshotRepository.findByIdOptional(snapshotId)
                .map(this::toDto)
                .orElseThrow(() -> new EntityNotFoundException("Snapshot is not found; id=" + snapshotId));
    }

    private InstrumentSnapshotDto toDto(InstrumentSnapshot instrumentSnapshot) {
        return switch (instrumentSnapshot.getType()) {
            case BOND -> snapshotMapper.bondSnapshotToDto(
                    bondSnapshotRepository.findWithDetailsById(instrumentSnapshot.getId()).orElseThrow(
                            () -> new EntityNotFoundException(
                                    "Bond snapshot is not found; id=" + instrumentSnapshot.getId()
                            )
                    )
            );
        };
    }

    private CurrencySnapshot managed(Optional<CurrencySnapshot> currencySnapshot) {
        return currencySnapshot
                .map(snapshot -> currencySnapshotRepository.findById(snapshot.getId()))
                .orElse(null);
    }
}
