package team.anonyms.stockcalculator.parsingservice.dto.kafka;

import io.quarkus.runtime.annotations.RegisterForReflection;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.InstrumentSnapshotDto;

import java.util.UUID;

/**
 * Answer to a {@link ParsingRequest}. It is sent even if parsing fails, so the risk service never waits forever.
 *
 * @param errorMessage {@code null} if {@code status} is SUCCESS
 * @param instrumentSnapshot {@code null} if {@code status} is FAILED
 */
@RegisterForReflection
public record ParsingResult(
        UUID scenarioId,
        UUID hypotheticalTradeId,
        String isin,
        Status status,
        String errorMessage,
        InstrumentSnapshotDto instrumentSnapshot
) {
    public enum Status {
        SUCCESS,
        FAILED
    }

    public static ParsingResult success(ParsingRequest request, InstrumentSnapshotDto instrumentSnapshot) {
        return new ParsingResult(
                request.scenarioId(),
                request.hypotheticalTradeId(),
                request.isin(),
                Status.SUCCESS,
                null,
                instrumentSnapshot
        );
    }

    public static ParsingResult failure(ParsingRequest request, String errorMessage) {
        return new ParsingResult(
                request.scenarioId(),
                request.hypotheticalTradeId(),
                request.isin(),
                Status.FAILED,
                errorMessage,
                null
        );
    }
}
