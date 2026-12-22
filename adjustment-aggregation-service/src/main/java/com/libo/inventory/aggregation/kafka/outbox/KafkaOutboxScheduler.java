package com.libo.inventory.aggregation.kafka.outbox;

import com.libo.inventory.aggregation.kafka.publisher.AdjustmentAggregatedPublisher;
import com.libo.inventory.common.kafka.outbox.OutboxScheduler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "aggregation.kafka.outbox.enabled", havingValue = "true")
public class KafkaOutboxScheduler extends OutboxScheduler {
    public KafkaOutboxScheduler(KafkaOutboxRepository records, AdjustmentAggregatedPublisher publisher,
            @Value("${aggregation.kafka.outbox.batch-size}") int batchSize,
            @Value("${aggregation.kafka.outbox.lease-seconds}") int leaseSeconds,
            @Value("${aggregation.kafka.outbox.max-retries}") int maxRetries,
            @Value("${aggregation.kafka.outbox.initial-backoff-seconds}") int initialDelay,
            @Value("${aggregation.kafka.outbox.max-backoff-seconds}") int maxDelay,
            @Value("${kafka.producer.delivery-timeout-ms}") int deliveryTimeoutMs,
            @Value("${kafka.producer.max-block-ms}") int maxBlockMs) {
        super(records, publisher::publish, batchSize, leaseSeconds, maxRetries,
                initialDelay, maxDelay, deliveryTimeoutMs, maxBlockMs);
    }
}
