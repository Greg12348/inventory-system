package com.libo.inventory.common.kafka.event;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Shared JSON envelope. Each service defines the data carried by its events. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record KafkaEvent<T>(UUID eventId, String eventType, int eventVersion, Instant occurredAt, T data) {
    public KafkaEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(data, "data");
        if (eventType == null || eventType.isBlank() || eventVersion < 1) {
            throw new IllegalArgumentException("Expected an event type and a positive version");
        }
    }
}
