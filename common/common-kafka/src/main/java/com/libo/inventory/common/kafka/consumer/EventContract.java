package com.libo.inventory.common.kafka.consumer;

import com.libo.inventory.common.kafka.event.KafkaEvent;
import tools.jackson.databind.ObjectMapper;

/** Older versions must be explicitly compatible with the same payload class. */
public record EventContract<T>(Class<T> payloadType, String type, int version) {
    public KafkaEvent<T> read(ObjectMapper mapper, String payload) {
        return readCompatible(mapper, payload, java.util.Set.of());
    }

    public KafkaEvent<T> readCompatible(ObjectMapper mapper, String payload, java.util.Set<Integer> legacyVersions) {
        if (payload == null) {
            throw new IllegalArgumentException("Missing payload for " + type);
        }
        var envelope = mapper.getTypeFactory().constructParametricType(KafkaEvent.class, payloadType);
        KafkaEvent<T> event = mapper.readValue(payload, envelope);
        if (event == null) {
            throw new IllegalArgumentException("Null event for " + type);
        }
        if (!type.equals(event.eventType()) ||
                (version != event.eventVersion() && !legacyVersions.contains(event.eventVersion()))) {
            throw new IllegalArgumentException("Unsupported event type or version for " + type);
        }
        return event;
    }
}
