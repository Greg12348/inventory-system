package com.libo.inventory.approval.kafka.event;

import com.libo.inventory.common.contracts.kafka.AdjustmentApprovedData;
import com.libo.inventory.common.kafka.event.KafkaEvent;
import java.util.UUID;

public final class AdjustmentApprovedEvent {
    private AdjustmentApprovedEvent() {}

    public static KafkaEvent<AdjustmentApprovedData> approved(UUID eventId, AdjustmentApprovedData data) {
        return new KafkaEvent<>(eventId, AdjustmentApprovedData.EVENT_TYPE,
                AdjustmentApprovedData.EVENT_VERSION, data.decidedAt(), data);
    }
}
