package com.libo.inventory.approval.kafka.publisher;

import com.libo.inventory.common.kafka.outbox.KafkaOutboxEvent;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.*;

class AdjustmentApprovedPublisherTest {
    @Test
    void passesStoredJsonWithoutEncodingItAgain() {
        KafkaTemplate<String, String> kafka = mock();
        var event = new KafkaOutboxEvent(UUID.randomUUID(), "topic", "1:2", "{\"quantity\":5}", 0, 1, "owner");
        var ack = new CompletableFuture<SendResult<String, String>>();
        when(kafka.send("topic", "1:2", "{\"quantity\":5}")).thenReturn(ack);
        assertSame(ack, new AdjustmentApprovedPublisher(kafka).publish(event));
    }
}
