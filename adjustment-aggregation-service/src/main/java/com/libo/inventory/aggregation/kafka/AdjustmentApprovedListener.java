package com.libo.inventory.aggregation.kafka;

import com.libo.inventory.aggregation.kafka.event.AdjustmentApprovedEvent;
import com.libo.inventory.aggregation.repository.ApprovedAdjustmentRepository;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class AdjustmentApprovedListener {
    private final ObjectMapper mapper;
    private final ApprovedAdjustmentRepository repository;

    public AdjustmentApprovedListener(ObjectMapper mapper, ApprovedAdjustmentRepository repository) {
        this.mapper = mapper;
        this.repository = repository;
    }

    @KafkaListener(id = "approved-adjustments", idIsGroup = false,
            topics = "${aggregation.kafka.topic.adjustment-approved}")
    public void consume(ConsumerRecord<String, String> record) {
        var event = AdjustmentApprovedEvent.read(mapper, record.value());
        var data = event.data();
        if (!(data.storeId() + ":" + data.productId()).equals(record.key())) {
            throw new IllegalArgumentException("Kafka key does not match the approved store and product");
        }
        repository.store(event);
    }
}
