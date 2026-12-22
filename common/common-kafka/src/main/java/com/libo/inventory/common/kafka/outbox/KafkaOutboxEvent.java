package com.libo.inventory.common.kafka.outbox;

import java.util.UUID;

/** A leased delivery. Retries reuse the exact stored key and JSON. */
public record KafkaOutboxEvent(UUID eventId, String topic, String messageKey, String payload,
                               int retryCount, long version, String owner) {}
