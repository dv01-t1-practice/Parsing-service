package team.anonyms.stockcalculator.parsingservice.service.client;

import com.fasterxml.jackson.databind.JsonNode;
import io.quarkus.rest.client.reactive.ClientQueryParam;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.rest.client.annotation.RegisterClientHeaders;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;
import org.jboss.resteasy.reactive.RestPath;
import org.jboss.resteasy.reactive.RestQuery;

/**
 * Client of MOEX ISS (<a href="https://iss.moex.com/iss/reference/">reference</a>).
 * Every request asks only for the blocks and columns the service needs: responses stay small and fast.
 */
@RegisterRestClient(configKey = "moex-iss")
@RegisterClientHeaders(MoexIssHeadersFactory.class)
@ClientQueryParam(name = "iss.meta", value = "off")
@Produces(MediaType.APPLICATION_JSON)
public interface MoexIssClient {
    String SEARCH_COLUMNS = "secid,isin,shortname,name,is_traded,type,group,primary_boardid";

    String SECURITY_BLOCKS = "description,boards";
    String DESCRIPTION_COLUMNS = "name,value";
    String BOARDS_COLUMNS = "boardid,market,engine,is_primary,is_traded";

    String BOARD_SECURITY_BLOCKS = "securities,marketdata_yields";
    String BOARD_SECURITY_COLUMNS = "SECID,BOARDID,SHORTNAME,SECNAME,ISIN,FACEUNIT,CURRENCYID,FACEVALUE,LOTSIZE," +
            "COUPONVALUE,COUPONPERCENT,COUPONPERIOD,NEXTCOUPON,MATDATE,OFFERDATE";
    String BOARD_MARKETDATA_YIELDS_COLUMNS = "YIELDDATE,YIELDDATETYPE";

    String HISTORY_BLOCKS = "history";
    String HISTORY_COLUMNS = "TRADEDATE,LEGALCLOSEPRICE,WAPRICE,YIELDATWAP,CLOSE,YIELDCLOSE,MARKETPRICE3,ACCINT,FACEVALUE";

    String BONDIZATION_BLOCKS = "coupons,amortizations,offers";
    String COUPONS_COLUMNS = "coupondate,startdate,facevalue,value,valueprc";
    String AMORTIZATIONS_COLUMNS = "amortdate,facevalue,value,valueprc";
    String OFFERS_COLUMNS = "offerdate,facevalue,price,value";

    String INDICATIVE_RATES_BLOCKS = "securities";

    /**
     * Order book of the currency market
     */
    String CURRENCY_ORDER_BOOK = "CETS";
    /**
     * Negotiated deals of the currency market. It lists the same securities as the order book.
     */
    String CURRENCY_NEGOTIATED_DEALS = "CNGD";
    String CURRENCY_PAIRS_BLOCKS = "securities";
    String CURRENCY_PAIRS_COLUMNS = "SECID,SHORTNAME,FACEUNIT,CURRENCYID";
    String CURRENCY_RATES_BLOCKS = "securities,marketdata";
    String CURRENCY_RATES_SECURITIES_COLUMNS =
            "SECID,SHORTNAME,FACEVALUE,FACEUNIT,CURRENCYID,PREVWAPRICE,PREVPRICE,PREVDATE";
    String CURRENCY_RATES_MARKETDATA_COLUMNS = "SECID,WAPRICE,LAST,SYSTIME";

    /**
     * Full-text search of securities, e.g. by ISIN
     */
    @GET
    @Path("/iss/securities.json")
    Uni<JsonNode> searchSecurities(
            @RestQuery("q") String query,
            @RestQuery("securities.columns") String columns
    );

    /**
     * Description of a security and the boards it is traded on
     */
    @GET
    @Path("/iss/securities/{secId}.json")
    Uni<JsonNode> security(
            @RestPath("secId") String secId,
            @RestQuery("iss.only") String blocks,
            @RestQuery("description.columns") String descriptionColumns,
            @RestQuery("boards.columns") String boardsColumns
    );

    /**
     * Static data and market data of a security on a board, e.g. {@code /engines/stock/markets/bonds/boards/TQOB}
     */
    @GET
    @Path("/iss/engines/{engine}/markets/{market}/boards/{boardId}/securities/{secId}.json")
    Uni<JsonNode> boardSecurity(
            @RestPath("engine") String engine,
            @RestPath("market") String market,
            @RestPath("boardId") String boardId,
            @RestPath("secId") String secId,
            @RestQuery("iss.only") String blocks,
            @RestQuery("securities.columns") String securitiesColumns,
            @RestQuery("marketdata_yields.columns") String marketDataYieldsColumns
    );

    /**
     * Results of the last trading days of a security on a board, up to {@code till} (yyyy-MM-dd), the latest first.
     * A trading day has results even without trades, e.g. the official closing price.
     */
    @GET
    @Path("/iss/history/engines/{engine}/markets/{market}/boards/{boardId}/securities/{secId}.json")
    @ClientQueryParam(name = "sort_order", value = "desc")
    @ClientQueryParam(name = "limit", value = "10")
    Uni<JsonNode> history(
            @RestPath("engine") String engine,
            @RestPath("market") String market,
            @RestPath("boardId") String boardId,
            @RestPath("secId") String secId,
            @RestQuery("till") String till,
            @RestQuery("iss.only") String blocks,
            @RestQuery("history.columns") String columns
    );

    /**
     * Schedule of coupons, amortizations and offers of a bond, starting from {@code from} (yyyy-MM-dd)
     */
    @GET
    @Path("/iss/securities/{secId}/bondization.json")
    @ClientQueryParam(name = "limit", value = "unlimited")
    Uni<JsonNode> bondization(
            @RestPath("secId") String secId,
            @RestQuery("from") String from,
            @RestQuery("iss.only") String blocks,
            @RestQuery("coupons.columns") String couponsColumns,
            @RestQuery("amortizations.columns") String amortizationsColumns,
            @RestQuery("offers.columns") String offersColumns
    );

    /**
     * Today's indicative rates of currencies to ruble (USD/RUB, CNY/RUB, ...), fixed at MOEX clearings
     */
    @GET
    @Path("/iss/statistics/engines/futures/markets/indicativerates/securities.json")
    Uni<JsonNode> indicativeRates(@RestQuery("iss.only") String blocks);

    /**
     * Securities of a board of the MOEX currency market: currency pairs, swaps and precious metals. Some networks
     * freeze a connection to ISS after ~18 KB of a response, so a request asks for a few columns of every security
     * (about 10 KB), or for the prices of some of them.
     *
     * @param boardId e.g. {@link #CURRENCY_ORDER_BOOK}
     * @param secIds codes of the securities separated by commas, or {@code null} for every security of the board
     */
    @GET
    @Path("/iss/engines/currency/markets/selt/boards/{boardId}/securities.json")
    Uni<JsonNode> currencyBoard(
            @RestPath("boardId") String boardId,
            @RestQuery("securities") String secIds,
            @RestQuery("iss.only") String blocks,
            @RestQuery("securities.columns") String securitiesColumns,
            @RestQuery("marketdata.columns") String marketDataColumns
    );
}
