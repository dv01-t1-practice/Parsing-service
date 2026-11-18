package team.anonyms.stockcalculator.parsingservice.service;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import team.anonyms.stockcalculator.parsingservice.exception.UnsupportedInstrumentException;
import team.anonyms.stockcalculator.parsingservice.service.client.MoexIssClient;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexAuthenticator;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexBondParser;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexIssRequests;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Parses instruments from MOEX ISS:
 * <ol>
 *     <li>{@code /iss/securities.json?q={isin}}: MOEX security code by ISIN;</li>
 *     <li>{@code /iss/securities/{secId}.json}: description and the primary board;</li>
 *     <li>{@code /iss/engines/stock/markets/bonds/boards/{board}/securities/{secId}.json}: price, accrued interest,
 *     yield and duration;</li>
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

    public ParsingService(
            @RestClient MoexIssClient moexIssClient,
            MoexIssRequests moexIssRequests,
            MoexAuthenticator moexAuthenticator,
            MoexBondParser moexBondParser
    ) {
        this.moexIssClient = moexIssClient;
        this.moexIssRequests = moexIssRequests;
        this.moexAuthenticator = moexAuthenticator;
        this.moexBondParser = moexBondParser;
    }

    /**
     * Makes blocking requests, so it must not be invoked from an I/O thread
     *
     * @param code ISIN or MOEX security code
     */
    public MoexBondParser.ParsedBond parseBond(String code) {
        moexAuthenticator.refreshIfNeeded();
        Instant fetchedAt = Instant.now();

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
                    "Only bonds are supported; isin=" + security.isin() + "; market=" + securityInfo.market()
            );
        }

        JsonNode board = moexIssRequests.execute(
                "board security; secId=" + security.secId() + "; board=" + securityInfo.boardId(),
                () -> moexIssClient.boardSecurity(
                        securityInfo.engine(),
                        securityInfo.market(),
                        securityInfo.boardId(),
                        security.secId(),
                        MoexIssClient.BOARD_SECURITY_BLOCKS,
                        MoexIssClient.BOARD_SECURITY_COLUMNS,
                        MoexIssClient.BOARD_MARKETDATA_COLUMNS,
                        MoexIssClient.BOARD_MARKETDATA_YIELDS_COLUMNS,
                        MoexIssClient.BOARD_DATAVERSION_COLUMNS
                )
        );

        // Payments up to the settle date are filtered out by the parser; today is never after the settle date
        JsonNode bondization = moexIssRequests.execute(
                "bondization; secId=" + security.secId(),
                () -> moexIssClient.bondization(
                        security.secId(),
                        LocalDate.ofInstant(fetchedAt, MoexBondParser.MOSCOW).toString(),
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
                bondization,
                fetchedAt
        );

        log.atInfo()
                .setMessage("Bond is parsed")
                .addKeyValue("isin", parsedBond.instrumentSnapshot().getIsin())
                .addKeyValue("secId", security.secId())
                .addKeyValue("board", securityInfo.boardId())
                .addKeyValue("cleanPrice", parsedBond.bondSnapshot().getCleanPrice())
                .addKeyValue("priceSource", parsedBond.bondSnapshot().getPriceSource())
                .addKeyValue("cashFlows", parsedBond.bondSnapshot().getCashFlows().size())
                .log();

        return parsedBond;
    }
}
