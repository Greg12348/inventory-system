package com.libo.inventory.approval.kafka.outbox;

import com.libo.inventory.approval.kafka.publisher.AdjustmentApprovedPublisher;
import com.libo.inventory.common.kafka.outbox.OutboxScheduler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "approval.kafka.outbox.enabled", havingValue = "true")
public class KafkaOutboxScheduler extends OutboxScheduler {
    public KafkaOutboxScheduler(KafkaOutboxRepository records, AdjustmentApprovedPublisher publisher,
            @Value("${approval.kafka.outbox.batch-size}") int batchSize,
            @Value("${approval.kafka.outbox.lease-seconds}") int leaseSeconds,
            @Value("${approval.kafka.outbox.max-retries}") int maxRetries,
            @Value("${approval.kafka.outbox.initial-backoff-seconds}") int initialDelay,
            @Value("${approval.kafka.outbox.max-backoff-seconds}") int maxDelay,
            @Value("${kafka.producer.delivery-timeout-ms}") int deliveryTimeoutMs,
            @Value("${kafka.producer.max-block-ms}") int maxBlockMs) {
        super(records, publisher::publish, batchSize, leaseSeconds, maxRetries,
                initialDelay, maxDelay, deliveryTimeoutMs, maxBlockMs);
    }
}
