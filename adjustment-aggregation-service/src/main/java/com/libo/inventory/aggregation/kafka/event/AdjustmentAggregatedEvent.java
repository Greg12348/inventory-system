package com.libo.inventory.aggregation.kafka.event;

import com.libo.inventory.common.contracts.kafka.AdjustmentAggregatedData;
import com.libo.inventory.common.kafka.event.KafkaEvent;
import java.time.Instant;
import java.util.UUID;

public final class AdjustmentAggregatedEvent {
    private AdjustmentAggregatedEvent() {}

    public static KafkaEvent<AdjustmentAggregatedData> create(AdjustmentAggregatedData data) {
        return new KafkaEvent<>(UUID.randomUUID(), AdjustmentAggregatedData.EVENT_TYPE,
                AdjustmentAggregatedData.EVENT_VERSION, Instant.now(), data);
    }
}
