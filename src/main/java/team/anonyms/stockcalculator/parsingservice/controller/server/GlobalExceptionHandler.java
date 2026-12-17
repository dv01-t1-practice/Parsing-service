package team.anonyms.stockcalculator.parsingservice.controller.server;

import com.fasterxml.jackson.databind.exc.InvalidDefinitionException;
import io.vertx.core.http.HttpServerRequest;
import jakarta.persistence.EntityNotFoundException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import lombok.extern.slf4j.Slf4j;
import org.jboss.resteasy.reactive.RestResponse;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;
import team.anonyms.stockcalculator.parsingservice.dto.ErrorMessage;
import team.anonyms.stockcalculator.parsingservice.exception.InstrumentNotFoundException;
import team.anonyms.stockcalculator.parsingservice.exception.InvalidInputException;
import team.anonyms.stockcalculator.parsingservice.exception.MarketDataUnavailableException;
import team.anonyms.stockcalculator.parsingservice.exception.UnsupportedInstrumentException;

import java.util.UUID;

/**
 * Answers every failed request with {@link ErrorMessage} as JSON, the same way the risk service does
 */
@Slf4j
@SuppressWarnings(value = {"unused"})
public class GlobalExceptionHandler {
    private static final String CHECK_API_DOCS = "Please, check the request in the API docs: /q/swagger-ui";
    /**
     * JAX-RS has no constant for 422
     */
    private static final Response.StatusType UNPROCESSABLE_CONTENT = new Response.StatusType() {
        @Override
        public int getStatusCode() {
            return 422;
        }

        @Override
        public Response.Status.Family getFamily() {
            return Response.Status.Family.CLIENT_ERROR;
        }

        @Override
        public String getReasonPhrase() {
            return "Unprocessable Content";
        }
    };

    @ServerExceptionMapper(EntityNotFoundException.class)
    public RestResponse<ErrorMessage> handleEntityNotFoundException(EntityNotFoundException e) {
        log.atError()
                .setMessage(e.getMessage())
                .log();

        return error(
                Response.Status.NOT_FOUND,
                e.getMessage(),
                "Please, take the snapshot ID from a risk metric calculation result or from an instrument snapshot"
        );
    }

    /**
     * Input a user can fix, e.g. an ISIN with a typo
     */
    @ServerExceptionMapper(InvalidInputException.class)
    public RestResponse<ErrorMessage> handleInvalidInputException(InvalidInputException e, HttpServerRequest request) {
        log.atWarn()
                .setMessage("Input of the request is not valid")
                .addKeyValue("method", request.method())
                .addKeyValue("path", request.path())
                .addKeyValue("reason", e.getMessage())
                .log();

        return error(Response.Status.BAD_REQUEST, e.getMessage(), e.getProbableSolution());
    }

    /**
     * The ISIN is valid, but MOEX has no instrument with it
     */
    @ServerExceptionMapper(InstrumentNotFoundException.class)
    public RestResponse<ErrorMessage> handleInstrumentNotFoundException(InstrumentNotFoundException e) {
        log.atWarn()
                .setMessage(e.getMessage())
                .log();

        return error(
                Response.Status.NOT_FOUND,
                e.getMessage(),
                "Please, check the ISIN: e.g. find the bond on moex.com and copy its ISIN"
        );
    }

    /**
     * MOEX has the instrument, but it is not a bond, e.g. a share
     */
    @ServerExceptionMapper(UnsupportedInstrumentException.class)
    public RestResponse<ErrorMessage> handleUnsupportedInstrumentException(UnsupportedInstrumentException e) {
        log.atWarn()
                .setMessage(e.getMessage())
                .log();

        return error(UNPROCESSABLE_CONTENT, e.getMessage(), "Please, enter the ISIN of a bond");
    }

    /**
     * MOEX has not answered after all attempts, or has not published the data
     */
    @ServerExceptionMapper(MarketDataUnavailableException.class)
    public RestResponse<ErrorMessage> handleMarketDataUnavailableException(MarketDataUnavailableException e) {
        log.atWarn()
                .setMessage(e.getMessage())
                .log();

        return error(Response.Status.SERVICE_UNAVAILABLE, e.getMessage(), "Please, try again in a few minutes");
    }

    /**
     * Errors found by JAX-RS before an endpoint is called, e.g. a parameter that cannot be converted
     */
    @ServerExceptionMapper(WebApplicationException.class)
    public RestResponse<ErrorMessage> handleWebApplicationException(
            WebApplicationException e,
            HttpServerRequest request
    ) {
        Response response = e.getResponse();
        String endpoint = "method=" + request.method() + "; path=" + request.path();

        log.atWarn()
                .setMessage("Request is rejected")
                .addKeyValue("status", response.getStatus())
                .addKeyValue("method", request.method())
                .addKeyValue("path", request.path())
                .addKeyValue("reason", e.getCause() != null ? e.getCause().toString() : e.getMessage())
                .log();

        // JAX-RS answers a query or a path parameter that cannot be converted, e.g. date=today, with 404
        if (response.getStatus() == 404 && e.getCause() != null) {
            return error(
                    Response.Status.BAD_REQUEST,
                    "Parameter of the request is not valid: " + messageOf(e.getCause()) + "; " + endpoint,
                    "Please, send IDs as UUIDs and dates as yyyy-MM-dd"
            );
        }

        return error(response.getStatusInfo(), "Request cannot be handled: " + e.getMessage() + "; " + endpoint,
                CHECK_API_DOCS);
    }

    /**
     * Any other exception is a bug of the service: its stack trace is logged with the ID the client gets.
     * {@link InvalidDefinitionException} is listed because Quarkus maps it itself with an empty body, e.g. when a
     * response cannot be serialized in the native image.
     */
    @ServerExceptionMapper({Exception.class, InvalidDefinitionException.class})
    public RestResponse<ErrorMessage> handleUnexpectedException(Exception e, HttpServerRequest request) {
        String errorId = UUID.randomUUID().toString();

        log.atError()
                .setMessage("Request has failed")
                .addKeyValue("errorId", errorId)
                .addKeyValue("method", request.method())
                .addKeyValue("path", request.path())
                .setCause(e)
                .log();

        return error(
                Response.Status.INTERNAL_SERVER_ERROR,
                "Internal error of the parsing service; errorId=" + errorId,
                "Please, resend the request later. If the error repeats, send the errorId to the developers"
        );
    }

    private static RestResponse<ErrorMessage> error(Response.StatusType status, String message, String solution) {
        return RestResponse.ResponseBuilder.create(status, new ErrorMessage(message, solution))
                // JSON even if a browser asks for HTML
                .type(MediaType.APPLICATION_JSON_TYPE)
                .build();
    }

    private static String messageOf(Throwable throwable) {
        return throwable.getMessage() != null ? throwable.getMessage() : throwable.getClass().getSimpleName();
    }
}
