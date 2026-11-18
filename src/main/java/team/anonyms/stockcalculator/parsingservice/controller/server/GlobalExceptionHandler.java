package team.anonyms.stockcalculator.parsingservice.controller.server;

import jakarta.persistence.EntityNotFoundException;
import jakarta.ws.rs.core.Response;
import lombok.extern.slf4j.Slf4j;
import org.jboss.resteasy.reactive.RestResponse;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;
import team.anonyms.stockcalculator.parsingservice.dto.ErrorMessage;

@Slf4j
@SuppressWarnings(value = {"unused"})
public class GlobalExceptionHandler {
    @ServerExceptionMapper(EntityNotFoundException.class)
    public RestResponse<ErrorMessage> handleEntityNotFoundException(EntityNotFoundException e) {
        log.atError()
                .setMessage(e.getMessage())
                .log();

        return RestResponse.ResponseBuilder.create(
                Response.Status.NOT_FOUND,
                new ErrorMessage(
                        e.getMessage(),
                        "Please, take the snapshot ID from a risk metric calculation result"
                )
        ).build();
    }
}
