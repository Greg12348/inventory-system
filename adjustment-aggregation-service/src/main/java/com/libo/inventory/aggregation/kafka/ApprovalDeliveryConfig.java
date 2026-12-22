package com.libo.inventory.aggregation.kafka;

import com.libo.inventory.common.kafka.delivery.DeadLetterHandlers;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;

@Configuration(proxyBeanMethods = false)
public class ApprovalDeliveryConfig {
    @Bean
    DeadLetterPublishingRecoverer approvalDeadLetters(KafkaTemplate<String, String> template,
            @Value("${aggregation.kafka.topic.adjustment-approved}") String source,
            @Value("${aggregation.kafka.topic.dead-letter}") String destination) {
        return DeadLetterHandlers.recoverer(template, source, destination);
    }

    @Bean
    DefaultErrorHandler kafkaErrorHandler(DeadLetterPublishingRecoverer recoverer) {
        return DeadLetterHandlers.forJsonEvents(recoverer, "Approval");
    }
}
