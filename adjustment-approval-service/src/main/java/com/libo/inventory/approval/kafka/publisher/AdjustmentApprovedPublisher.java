package com.libo.inventory.approval.kafka.publisher;

import com.libo.inventory.common.kafka.outbox.KafkaOutboxEvent;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

import java.util.concurrent.CompletableFuture;

@Component
public class AdjustmentApprovedPublisher {
    private final KafkaTemplate<String, String> kafka;

    public AdjustmentApprovedPublisher(KafkaTemplate<String, String> kafka) {
        this.kafka = kafka;
    }

    public CompletableFuture<SendResult<String, String>> publish(KafkaOutboxEvent event) {
        return kafka.send(event.topic(), event.messageKey(), event.payload());
    }
}
