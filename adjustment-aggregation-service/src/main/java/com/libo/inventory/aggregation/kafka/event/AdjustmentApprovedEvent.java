package com.libo.inventory.aggregation.kafka.event;

import com.libo.inventory.common.contracts.kafka.AdjustmentApprovedData;
import com.libo.inventory.common.kafka.consumer.EventContract;
import com.libo.inventory.common.kafka.event.KafkaEvent;
import tools.jackson.databind.ObjectMapper;

/** V2 omits requestType. Older outbox payloads still carry that extra field. */
public final class AdjustmentApprovedEvent {
    private static final EventContract<AdjustmentApprovedData> CONTRACT =
            new EventContract<>(AdjustmentApprovedData.class,
                    AdjustmentApprovedData.EVENT_TYPE, AdjustmentApprovedData.EVENT_VERSION);

    private AdjustmentApprovedEvent() {}

    public static KafkaEvent<AdjustmentApprovedData> read(ObjectMapper mapper, String payload) {
        var event = CONTRACT.readCompatible(mapper, payload, java.util.Set.of(1));
        if (!event.data().decidedAt().equals(event.occurredAt())) {
            throw new IllegalArgumentException("occurredAt must match decidedAt");
        }
        return event;
    }
}
