package com.libo.inventory.approval.kafka.outbox;

import com.libo.inventory.common.contracts.kafka.AdjustmentApprovedData;
import com.libo.inventory.common.kafka.outbox.JdbcKafkaOutbox;
import com.libo.inventory.approval.kafka.event.AdjustmentApprovedEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

@Repository
public class KafkaOutboxRepository extends JdbcKafkaOutbox {
    private final ObjectMapper mapper;
    private final String topic;

    public KafkaOutboxRepository(JdbcTemplate jdbc, ObjectMapper mapper,
            @Value("${approval.kafka.topic.adjustment-approved}") String topic) {
        super(jdbc);
        this.mapper = mapper;
        this.topic = topic;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID save(AdjustmentApprovedData data) {
        var event = AdjustmentApprovedEvent.approved(UUID.randomUUID(), data);
        jdbc.update("""
                INSERT INTO kafka_outbox_events (event_id, operation_id, topic, message_key, payload)
                VALUES (?, ?, ?, ?, ?)
                """, event.eventId().toString(), data.operationId().toString(), topic,
                data.storeId() + ":" + data.productId(), mapper.writeValueAsString(event));
        return event.eventId();
    }
}
