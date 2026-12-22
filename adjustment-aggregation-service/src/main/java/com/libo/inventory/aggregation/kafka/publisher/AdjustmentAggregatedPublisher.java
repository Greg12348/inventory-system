package com.libo.inventory.aggregation.kafka.publisher;

import com.libo.inventory.common.kafka.outbox.KafkaOutboxEvent;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "aggregation.kafka.outbox.enabled", havingValue = "true")
public class AdjustmentAggregatedPublisher implements DisposableBean {
    private final KafkaTemplate<String, String> kafka;

    public AdjustmentAggregatedPublisher(KafkaTemplate<String, String> template,
            @Value("${kafka.aggregate.secret}") String secret,
            @Value("${aggregation.kafka.publisher.jaas}") String jaas) {
        if (secret.isBlank()) {
            throw new IllegalArgumentException("Missing aggregation publisher credential");
        }
        kafka = new KafkaTemplate<>(template.getProducerFactory(), Map.of(
                "sasl.oauthbearer.client.credentials.client.id", "aggregation-kafka-producer",
                "sasl.oauthbearer.client.credentials.client.secret", secret,
                "sasl.oauthbearer.scope", "kafka.adjustment.aggregated.write",
                "sasl.jaas.config", jaas));
    }

    public CompletableFuture<SendResult<String, String>> publish(KafkaOutboxEvent event) {
        return kafka.send(event.topic(), event.messageKey(), event.payload());
    }

    @Override
    public void destroy() {
        kafka.destroy();
    }
}
