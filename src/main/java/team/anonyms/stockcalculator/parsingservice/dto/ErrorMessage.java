package team.anonyms.stockcalculator.parsingservice.dto;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * Body of every error response: the same fields as errors of the API gateway and the other services have.
 * <p>
 * Only exception mappers return it, and Quarkus does not register their types for reflection. Without
 * {@link RegisterForReflection} Jackson cannot serialize it in the native image, so every error becomes 500.
 */
@RegisterForReflection
public record ErrorMessage(
        String message,
        String probableSolution
) {
}
