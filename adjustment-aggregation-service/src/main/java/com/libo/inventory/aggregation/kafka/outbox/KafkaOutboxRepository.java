package com.libo.inventory.aggregation.kafka.outbox;

import com.libo.inventory.common.contracts.kafka.AdjustmentAggregatedData;
import com.libo.inventory.common.kafka.outbox.JdbcKafkaOutbox;
import com.libo.inventory.aggregation.kafka.event.AdjustmentAggregatedEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Repository
public class KafkaOutboxRepository extends JdbcKafkaOutbox {
    private final ObjectMapper mapper;
    private final String topic;

    public KafkaOutboxRepository(JdbcTemplate jdbc, ObjectMapper mapper,
            @Value("${aggregation.kafka.topic.adjustment-aggregated}") String topic) {
        super(jdbc);
        this.mapper = mapper;
        this.topic = topic;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void save(AdjustmentAggregatedData data) {
        var event = AdjustmentAggregatedEvent.create(data);
        jdbc.update("""
                INSERT INTO kafka_outbox_events (event_id, batch_id, store_id, product_id, total_quantity, adjustment_count, topic, message_key, payload)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, event.eventId().toString(), data.batchId().toString(), data.storeId(), data.productId(),
                data.totalQuantity(), data.adjustmentCount(), topic,
                data.storeId() + ":" + data.productId(), mapper.writeValueAsString(event));
    }
}
