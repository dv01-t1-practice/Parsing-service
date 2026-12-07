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

    String BOARD_SECURITY_BLOCKS = "securities,marketdata,marketdata_yields,dataversion";
    String BOARD_SECURITY_COLUMNS = "SECID,BOARDID,SHORTNAME,SECNAME,ISIN,FACEUNIT,CURRENCYID,FACEVALUE," +
            "FACEVALUEONSETTLEDATE,LOTSIZE,ACCRUEDINT,COUPONVALUE,COUPONPERCENT,COUPONPERIOD,NEXTCOUPON,MATDATE," +
            "OFFERDATE,SETTLEDATE,PREVPRICE,PREVWAPRICE,PREVLEGALCLOSEPRICE,YIELDATPREVWAPRICE";
    String BOARD_MARKETDATA_COLUMNS = "LAST,LCURRENTPRICE,MARKETPRICETODAY,MARKETPRICE,YIELD,DURATION,SYSTIME";
    String BOARD_MARKETDATA_YIELDS_COLUMNS = "PRICE,YIELDDATE,YIELDDATETYPE,EFFECTIVEYIELD,DURATION";
    String BOARD_DATAVERSION_COLUMNS = "trade_date";

    String BONDIZATION_BLOCKS = "coupons,amortizations,offers";
    String COUPONS_COLUMNS = "coupondate,startdate,facevalue,value,valueprc";
    String AMORTIZATIONS_COLUMNS = "amortdate,facevalue,value,valueprc";
    String OFFERS_COLUMNS = "offerdate,facevalue,price,value";

    String INDICATIVE_RATES_BLOCKS = "securities";

    String CURRENCY_BLOCKS = "securities,marketdata";
    String CURRENCY_SECURITIES_COLUMNS = "SECID,FACEVALUE,PREVWAPRICE,PREVPRICE,PREVDATE";
    String CURRENCY_MARKETDATA_COLUMNS = "WAPRICE,LAST,SYSTIME";

    String CURRENCY_BOARD_SECURITIES_BLOCKS = "securities";
    String CURRENCY_BOARD_SECURITIES_COLUMNS = "SECID,FACEVALUE,FACEUNIT,CURRENCYID,PREVWAPRICE,PREVPRICE,PREVDATE";
    String CURRENCY_BOARD_MARKETDATA_BLOCKS = "marketdata";
    String CURRENCY_BOARD_MARKETDATA_COLUMNS = "SECID,WAPRICE,LAST,SYSTIME";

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
            @RestQuery("marketdata.columns") String marketDataColumns,
            @RestQuery("marketdata_yields.columns") String marketDataYieldsColumns,
            @RestQuery("dataversion.columns") String dataVersionColumns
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
     * Quote of a currency pair of the MOEX currency market, e.g. {@code BYNRUB_TOM}
     */
    @GET
    @Path("/iss/engines/currency/markets/selt/boards/CETS/securities/{secId}.json")
    Uni<JsonNode> currencyPair(
            @RestPath("secId") String secId,
            @RestQuery("iss.only") String blocks,
            @RestQuery("securities.columns") String securitiesColumns,
            @RestQuery("marketdata.columns") String marketDataColumns
    );

    /**
     * Every security of the board of the MOEX currency market: currency pairs, swaps and precious metals. One block is
     * requested at a time, so every response stays small (about 12 KB).
     */
    @GET
    @Path("/iss/engines/currency/markets/selt/boards/CETS/securities.json")
    Uni<JsonNode> currencyBoard(
            @RestQuery("iss.only") String blocks,
            @RestQuery("securities.columns") String securitiesColumns,
            @RestQuery("marketdata.columns") String marketDataColumns
    );
}
