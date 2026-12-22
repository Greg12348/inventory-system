package com.libo.inventory.aggregation;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.ContainerProperties;

import static org.junit.jupiter.api.Assertions.*;

@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class KafkaConsumerConfigurationTest {
    @Autowired ConsumerFactory<?, ?> consumers;
    @Autowired org.springframework.kafka.config.KafkaListenerEndpointRegistry registry;
    @Autowired ConcurrentKafkaListenerContainerFactory<?, ?> listeners;
    @Value("${aggregation.kafka.topic.adjustment-approved}") String topic;
    @Value("${spring.kafka.consumer.group-id}") String group;
    @Value("${spring.kafka.listener.auto-startup}") boolean enabled;
    @Value("${spring.kafka.listener.concurrency}") int concurrency;

    @Test
    void bindsConsumerAndListenerSettingsWithoutStartingKafka() {
        var listener = registry.getListenerContainer("approved-adjustments");
        assertNotNull(listener);
        assertEquals(concurrency, assertInstanceOf(ConcurrentMessageListenerContainer.class, listener).getConcurrency());
        assertFalse(listener.isRunning());
        assertArrayEquals(new String[]{topic}, listener.getContainerProperties().getTopics());
        var config = consumers.getConfigurationProperties();
        assertEquals("inventory.adjustment.approved", topic);
        assertFalse(group.isBlank());
        assertEquals(group, config.get(ConsumerConfig.GROUP_ID_CONFIG));
        assertEquals(StringDeserializer.class, config.get(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG));
        assertEquals(StringDeserializer.class, config.get(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG));
        assertEquals("earliest", config.get(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG));
        assertEquals(false, config.get(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG));
        assertEquals("false", config.get(ConsumerConfig.ALLOW_AUTO_CREATE_TOPICS_CONFIG));
        var container = listeners.createContainer(topic);
        assertEquals(ContainerProperties.AckMode.RECORD, container.getContainerProperties().getAckMode());
        assertEquals(concurrency, container.getConcurrency());
        assertEquals(enabled, container.isAutoStartup());
        assertFalse(container.isRunning());
    }
}
