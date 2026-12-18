package team.anonyms.stockcalculator.parsingservice.service;

import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityNotFoundException;
import jakarta.transaction.Transactional;
import lombok.extern.slf4j.Slf4j;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.CurrencySnapshotDto;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.InstrumentSnapshotDto;
import team.anonyms.stockcalculator.parsingservice.entity.CurrencySnapshot;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.BondSnapshot;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.InstrumentSnapshot;
import team.anonyms.stockcalculator.parsingservice.mapper.SnapshotMapper;
import team.anonyms.stockcalculator.parsingservice.repository.BondSnapshotRepository;
import team.anonyms.stockcalculator.parsingservice.repository.CurrencySnapshotRepository;
import team.anonyms.stockcalculator.parsingservice.repository.InstrumentSnapshotRepository;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexBondParser;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Snapshots are immutable. An instrument is parsed only when a calculation requests it, and at most once in a day
 * window (see {@link SnapshotWindow}): a snapshot taken in the current window is reused, so the warm data is
 * returned without requests to MOEX.
 * <p>
 * Requests to MOEX are made outside transactions, so a slow response never holds a database connection. Batches of
 * parsing requests are consumed one at a time, and their instruments are parsed one after another (see
 * {@link KafkaConsumerService}), so an instrument is never parsed twice concurrently.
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
    private final SnapshotWindow snapshotWindow;

    public SnapshotService(
            ParsingService parsingService,
            CurrencyRateService currencyRateService,
            InstrumentSnapshotRepository instrumentSnapshotRepository,
            BondSnapshotRepository bondSnapshotRepository,
            CurrencySnapshotRepository currencySnapshotRepository,
            SnapshotMapper snapshotMapper,
            SnapshotWindow snapshotWindow
    ) {
        this.parsingService = parsingService;
        this.currencyRateService = currencyRateService;
        this.instrumentSnapshotRepository = instrumentSnapshotRepository;
        this.bondSnapshotRepository = bondSnapshotRepository;
        this.currencySnapshotRepository = currencySnapshotRepository;
        this.snapshotMapper = snapshotMapper;
        this.snapshotWindow = snapshotWindow;
    }

    /**
     * @param isin ISIN or MOEX security code, as the risk service sends it
     * @return the code snapshots are looked up by: trimmed and in upper case
     */
    public static String normalizeCode(String isin) {
        return isin.trim().toUpperCase(Locale.ROOT);
    }

    /**
     * Looks only in the database, without requests to MOEX
     *
     * @param isin ISIN or MOEX security code
     * @return snapshot of the instrument taken in the current window
     */
    public Optional<InstrumentSnapshotDto> findSnapshotOfCurrentWindow(String isin) {
        String code = normalizeCode(isin);
        Instant windowStart = snapshotWindow.startOf(Instant.now());

        Optional<InstrumentSnapshotDto> warmSnapshot = QuarkusTransaction.requiringNew().call(
                () -> instrumentSnapshotRepository
                        .findLatestFetchedAfter(code, windowStart)
                        .map(this::toDto)
        );
        warmSnapshot.ifPresent(snapshot -> log.atInfo()
                .setMessage("Snapshot of the current window is reused, the instrument is not parsed")
                .addKeyValue("isin", code)
                .addKeyValue("snapshotId", snapshot.id())
                .addKeyValue("fetchedAt", snapshot.fetchedAt())
                .log());

        return warmSnapshot;
    }

    /**
     * @param isin ISIN or MOEX security code
     */
    public InstrumentSnapshotDto getOrCreateSnapshot(String isin) {
        String code = normalizeCode(isin);

        Optional<InstrumentSnapshotDto> warmSnapshot = findSnapshotOfCurrentWindow(code);
        if (warmSnapshot.isPresent()) {
            return warmSnapshot.get();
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
        return toDto(findSnapshot(snapshotId));
    }

    /**
     * @return snapshots of the rates a calculation with the instrument snapshot used: of its face currency and of its
     * settlement currency. Ruble has no snapshots, its rate is always 1, so the list is empty for ruble instruments.
     * @throws EntityNotFoundException if there is no snapshot with the ID
     */
    @Transactional
    public List<CurrencySnapshotDto> getCurrencySnapshotsBySnapshotId(UUID snapshotId) {
        InstrumentSnapshot instrumentSnapshot = findSnapshot(snapshotId);

        return switch (instrumentSnapshot.getType()) {
            case BOND -> {
                BondSnapshot bondSnapshot = findBondSnapshot(instrumentSnapshot.getId());

                yield Stream.of(bondSnapshot.getFaceCurrencySnapshot(), bondSnapshot.getSettlementCurrencySnapshot())
                        .filter(Objects::nonNull)
                        .map(snapshotMapper::currencySnapshotToDto)
                        .distinct()
                        .toList();
            }
        };
    }

    /**
     * @throws EntityNotFoundException if there is no currency snapshot with the ID
     */
    @Transactional
    public CurrencySnapshotDto getCurrencySnapshotById(UUID currencySnapshotId) {
        return currencySnapshotRepository.findByIdOptional(currencySnapshotId)
                .map(snapshotMapper::currencySnapshotToDto)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Currency snapshot is not found; id=" + currencySnapshotId
                ));
    }

    /**
     * @param date day of the window, today if {@code null}
     * @param currency ISO 4217 code, e.g. USD; {@code null} for every currency
     * @return snapshots taken in the window of the day, by currency, the latest first
     */
    @Transactional
    public List<CurrencySnapshotDto> getCurrencySnapshotsByDate(LocalDate date, String currency) {
        LocalDate windowDate = date != null ? date : snapshotWindow.dateOf(Instant.now());
        String currencyCode = currency == null || currency.isBlank()
                ? null
                : currency.strip().toUpperCase(Locale.ROOT);

        return currencySnapshotRepository.findAllFetchedBetween(
                        snapshotWindow.startOf(windowDate),
                        snapshotWindow.endOf(windowDate),
                        currencyCode
                )
                .stream()
                .map(snapshotMapper::currencySnapshotToDto)
                .toList();
    }

    private InstrumentSnapshot findSnapshot(UUID snapshotId) {
        return instrumentSnapshotRepository.findByIdOptional(snapshotId)
                .orElseThrow(() -> new EntityNotFoundException("Snapshot is not found; id=" + snapshotId));
    }

    private BondSnapshot findBondSnapshot(UUID instrumentSnapshotId) {
        return bondSnapshotRepository.findWithDetailsById(instrumentSnapshotId).orElseThrow(
                () -> new EntityNotFoundException("Bond snapshot is not found; id=" + instrumentSnapshotId)
        );
    }

    private InstrumentSnapshotDto toDto(InstrumentSnapshot instrumentSnapshot) {
        return switch (instrumentSnapshot.getType()) {
            case BOND -> snapshotMapper.bondSnapshotToDto(findBondSnapshot(instrumentSnapshot.getId()));
        };
    }

    private CurrencySnapshot managed(Optional<CurrencySnapshot> currencySnapshot) {
        return currencySnapshot
                .map(snapshot -> currencySnapshotRepository.findById(snapshot.getId()))
                .orElse(null);
    }
}
