package team.anonyms.stockcalculator.parsingservice.service;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import team.anonyms.stockcalculator.parsingservice.exception.InstrumentNotFoundException;
import team.anonyms.stockcalculator.parsingservice.exception.UnsupportedInstrumentException;
import team.anonyms.stockcalculator.parsingservice.service.client.MoexIssClient;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexAuthenticator;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexBondParser;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexIssRequests;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Parses instruments from MOEX ISS as of the end of the last trading day before the current day window: rates of
 * currencies are snapshotted at the start of the window (00:00), so a calculation takes prices and rates of the same
 * moment. Requests:
 * <ol>
 *     <li>{@code /iss/securities.json?q={isin}}: MOEX security code by ISIN;</li>
 *     <li>{@code /iss/securities/{secId}.json}: description and the primary board;</li>
 *     <li>{@code /iss/engines/stock/markets/bonds/boards/{board}/securities/{secId}.json}: static data of the bond
 *     and the date its yield is calculated to;</li>
 *     <li>{@code /iss/history/engines/stock/markets/bonds/boards/{board}/securities/{secId}.json}: results of the
 *     last trading days: price, yield, accrued interest and face value;</li>
 *     <li>{@code /iss/securities/{secId}/bondization.json}: future coupons, amortizations and offers.</li>
 * </ol>
 */
@Slf4j
@ApplicationScoped
public class ParsingService {
    private final MoexIssClient moexIssClient;
    private final MoexIssRequests moexIssRequests;
    private final MoexAuthenticator moexAuthenticator;
    private final MoexBondParser moexBondParser;
    private final SnapshotWindow snapshotWindow;

    public ParsingService(
            @RestClient MoexIssClient moexIssClient,
            MoexIssRequests moexIssRequests,
            MoexAuthenticator moexAuthenticator,
            MoexBondParser moexBondParser,
            SnapshotWindow snapshotWindow
    ) {
        this.moexIssClient = moexIssClient;
        this.moexIssRequests = moexIssRequests;
        this.moexAuthenticator = moexAuthenticator;
        this.moexBondParser = moexBondParser;
        this.snapshotWindow = snapshotWindow;
    }

    private record FoundBond(MoexBondParser.IssSecurity security, MoexBondParser.SecurityInfo securityInfo) {
    }

    /**
     * Finds a bond on MOEX without its market data: only the first two requests of {@link #parseBond(String)} are
     * made. Makes blocking requests, so it must not be invoked from an I/O thread.
     *
     * @param code ISIN or MOEX security code
     * @throws InstrumentNotFoundException if MOEX has no instrument with the code
     * @throws UnsupportedInstrumentException if the instrument is not a bond
     */
    public MoexBondParser.IssSecurity findBond(String code) {
        moexAuthenticator.refreshIfNeeded();

        return findBondOnMoex(code).security();
    }

    /**
     * Makes blocking requests, so it must not be invoked from an I/O thread
     *
     * @param code ISIN or MOEX security code
     */
    public MoexBondParser.ParsedBond parseBond(String code) {
        moexAuthenticator.refreshIfNeeded();
        Instant fetchedAt = Instant.now();
        LocalDate dayBeforeWindow = snapshotWindow.dateOf(fetchedAt).minusDays(1);

        FoundBond foundBond = findBondOnMoex(code);
        MoexBondParser.IssSecurity security = foundBond.security();
        MoexBondParser.SecurityInfo securityInfo = foundBond.securityInfo();

        JsonNode board = moexIssRequests.execute(
                "board security; secId=" + security.secId() + "; board=" + securityInfo.boardId(),
                () -> moexIssClient.boardSecurity(
                        securityInfo.engine(),
                        securityInfo.market(),
                        securityInfo.boardId(),
                        security.secId(),
                        MoexIssClient.BOARD_SECURITY_BLOCKS,
                        MoexIssClient.BOARD_SECURITY_COLUMNS,
                        MoexIssClient.BOARD_MARKETDATA_YIELDS_COLUMNS
                )
        );

        MoexBondParser.EndOfDay endOfDay = moexBondParser.parseEndOfDay(
                moexIssRequests.execute(
                        "history; secId=" + security.secId() + "; board=" + securityInfo.boardId()
                                + "; till=" + dayBeforeWindow,
                        () -> moexIssClient.history(
                                securityInfo.engine(),
                                securityInfo.market(),
                                securityInfo.boardId(),
                                security.secId(),
                                dayBeforeWindow.toString(),
                                MoexIssClient.HISTORY_BLOCKS,
                                MoexIssClient.HISTORY_COLUMNS
                        )
                ),
                security,
                securityInfo
        );

        // Payments up to the settle date are filtered out by the parser; the trading day is the settle date
        JsonNode bondization = moexIssRequests.execute(
                "bondization; secId=" + security.secId(),
                () -> moexIssClient.bondization(
                        security.secId(),
                        endOfDay.tradeDate().toString(),
                        MoexIssClient.BONDIZATION_BLOCKS,
                        MoexIssClient.COUPONS_COLUMNS,
                        MoexIssClient.AMORTIZATIONS_COLUMNS,
                        MoexIssClient.OFFERS_COLUMNS
                )
        );

        MoexBondParser.ParsedBond parsedBond = moexBondParser.parseBond(
                security,
                securityInfo,
                board,
                endOfDay,
                bondization,
                fetchedAt
        );

        log.atInfo()
                .setMessage("Bond is parsed")
                .addKeyValue("isin", parsedBond.instrumentSnapshot().getIsin())
                .addKeyValue("secId", security.secId())
                .addKeyValue("board", securityInfo.boardId())
                .addKeyValue("tradeDate", endOfDay.tradeDate())
                .addKeyValue("cleanPrice", parsedBond.bondSnapshot().getCleanPrice())
                .addKeyValue("priceSource", parsedBond.bondSnapshot().getPriceSource())
                .addKeyValue("cashFlows", parsedBond.bondSnapshot().getCashFlows().size())
                .log();

        return parsedBond;
    }

    private FoundBond findBondOnMoex(String code) {
        MoexBondParser.IssSecurity security = moexBondParser.findSecurity(
                moexIssRequests.execute(
                        "search; isin=" + code,
                        () -> moexIssClient.searchSecurities(code, MoexIssClient.SEARCH_COLUMNS)
                ),
                code
        );

        MoexBondParser.SecurityInfo securityInfo = moexBondParser.parseSecurityInfo(
                moexIssRequests.execute(
                        "security; secId=" + security.secId(),
                        () -> moexIssClient.security(
                                security.secId(),
                                MoexIssClient.SECURITY_BLOCKS,
                                MoexIssClient.DESCRIPTION_COLUMNS,
                                MoexIssClient.BOARDS_COLUMNS
                        )
                ),
                security
        );

        if (!securityInfo.isBond()) {
            throw new UnsupportedInstrumentException(
                    "Instrument with ISIN " + security.isin() + " is not a bond, and only bonds are supported; market="
                            + securityInfo.market()
            );
        }

        return new FoundBond(security, securityInfo);
    }
}
