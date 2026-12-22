package com.libo.inventory.approval.kafka.outbox;

import com.libo.inventory.common.kafka.outbox.KafkaOutboxEvent;
import com.libo.inventory.approval.repository.ApprovalRecordRepository.ApprovalCompleted;
import com.libo.inventory.approval.kafka.publisher.AdjustmentApprovedPublisher;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.mockito.Mockito.*;

class KafkaOutboxSchedulerTest {
    private final KafkaOutboxRepository records = mock();
    private final AdjustmentApprovedPublisher publisher = mock();
    private final KafkaOutboxScheduler scheduler =
            new KafkaOutboxScheduler(records, publisher, 50, 60, 10, 5, 300, 30000, 10000);

    @Test
    void refusesLeaseShorterThanTotalSendTime() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new KafkaOutboxScheduler(records, publisher, 50, 40, 10, 5, 300, 30000, 10000));
    }

    private KafkaOutboxEvent prepare(int retries) {
        var event = new KafkaOutboxEvent(UUID.randomUUID(), "topic", "1:2", "{}", retries, 1, "owner");
        String id = event.eventId().toString();
        when(records.due(50)).thenReturn(List.of(id));
        when(records.claim(id, 60)).thenReturn(Optional.of(event));
        return event;
    }

    @Test
    void pollingCannotResendAfterImmediateDelivery() {
        var event = prepare(0);
        String id = event.eventId().toString();
        when(records.claim(id, 60)).thenReturn(Optional.of(event)).thenReturn(Optional.empty());
        when(publisher.publish(event)).thenReturn(CompletableFuture.completedFuture(null));
        when(records.markSent(event)).thenReturn(true);
        try {
            scheduler.onEnqueued(new ApprovalCompleted(event.eventId()));
            verify(records, timeout(2000)).markSent(event);
            scheduler.dispatch();
            verify(records, times(2)).claim(id, 60);
            verify(publisher, times(1)).publish(event);
        } finally {
            scheduler.destroy();
        }
    }

    @Test
    void ackMarksSent() {
        var event = prepare(0);
        when(publisher.publish(event)).thenReturn(CompletableFuture.completedFuture(null));
        when(records.markSent(event)).thenReturn(true);
        scheduler.dispatch();
        verify(records).markSent(event);
    }

    @Test
    void databaseFailureAfterAckDoesNotTriggerAnotherSendOrFailureWrite() {
        var event = prepare(0);
        when(publisher.publish(event)).thenReturn(CompletableFuture.completedFuture(null));
        when(records.markSent(event)).thenThrow(new DataAccessResourceFailureException("offline"));
        scheduler.dispatch();
        verify(records).markSent(event);
        verify(records, never()).markFailure(any(), any(), any());
        verify(publisher).publish(event);
    }

    @Test
    void asyncFailureBacksOff() {
        var event = prepare(2);
        when(publisher.publish(event)).thenReturn(CompletableFuture.failedFuture(new IllegalStateException()));
        scheduler.dispatch();
        verify(records).markFailure(event, "IllegalStateException", 20);
        verify(records, never()).markSent(any());
    }

    @Test
    void delayIsCapped() {
        var event = prepare(9);
        when(publisher.publish(event)).thenThrow(new IllegalStateException());
        scheduler.dispatch();
        verify(records).markFailure(event, "IllegalStateException", 300);
    }

    @Test
    void syncFailureCanExhaustRetries() {
        var event = prepare(10);
        when(publisher.publish(event)).thenThrow(new IllegalStateException());
        scheduler.dispatch();
        verify(records).markFailure(event, "IllegalStateException", null);
    }

    @Test
    void skipsLostClaim() {
        when(records.due(50)).thenReturn(List.of("claimed"));
        scheduler.dispatch();
        verifyNoInteractions(publisher);
    }
}
