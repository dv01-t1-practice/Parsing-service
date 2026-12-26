package team.anonyms.stockcalculator.parsingservice.service;

import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.junit.jupiter.api.Test;
import team.anonyms.stockcalculator.parsingservice.dto.kafka.ParsingRequest;
import team.anonyms.stockcalculator.parsingservice.dto.kafka.ParsingResult;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.InstrumentSnapshotDto;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class KafkaDeliveryTest {
    private final Emitter<ParsingResult> emitter = mock();
    private final SnapshotService snapshots = mock();

    @Test
    void lookupErrorFallsBackToParsingAndPreservesCorrelation() {
        var request = request();
        var snapshot = mock(InstrumentSnapshotDto.class);
        when(snapshots.findSnapshotOfCurrentWindow(request.isin())).thenThrow(new IllegalStateException("DB busy"));
        when(snapshots.getOrCreateSnapshot(request.isin())).thenReturn(snapshot);
        var producer = mock(KafkaProducerService.class);

        new KafkaConsumerService(snapshots, producer).consumeParsingRequests(List.of(request));

        verify(producer).sendParsingResult(ParsingResult.success(request, snapshot));
        verifyNoMoreInteractions(producer);
    }

    @Test
    void negativeAcknowledgementDoesNotResendOrBlockTheNextResult() {
        var producer = new KafkaProducerService();
        producer.parsingResultEmitter = emitter;
        var first = ParsingResult.failure(request(), "First");
        var next = ParsingResult.failure(request(), "Next");
        var pending = new CompletableFuture<Void>();
        when(emitter.send(first)).thenReturn(pending);
        when(emitter.send(next)).thenReturn(CompletableFuture.completedFuture(null));

        producer.sendParsingResult(first);
        pending.completeExceptionally(new IllegalStateException("Broker rejected the message"));
        producer.sendParsingResult(next);

        verify(emitter).send(first);
        verify(emitter).send(next);
        verifyNoMoreInteractions(emitter);
    }

    @Test
    void synchronousSendFailurePropagatesToCaller() {
        var producer = new KafkaProducerService();
        producer.parsingResultEmitter = emitter;
        var result = ParsingResult.failure(request(), "No data");
        when(emitter.send(result)).thenThrow(new IllegalStateException("Emitter closed"));

        assertThrows(IllegalStateException.class, () -> producer.sendParsingResult(result));
        verify(emitter).send(result);
    }

    private static ParsingRequest request() {
        return new ParsingRequest(UUID.randomUUID(), UUID.randomUUID(), "RU000A1038V6");
    }
}
