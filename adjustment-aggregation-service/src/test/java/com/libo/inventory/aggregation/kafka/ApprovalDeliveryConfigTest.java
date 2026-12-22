package com.libo.inventory.aggregation.kafka;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.KafkaHeaders;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ApprovalDeliveryConfigTest {
    private final ApprovalDeliveryConfig config = new ApprovalDeliveryConfig();
    private final ConsumerRecord<String,String> record = new ConsumerRecord<>("source", 1, 30, "1:101", "{");
    private final Consumer<?,?> consumer = mock();
    private final MessageListenerContainer container = mock();

    @Test
    void invalidJsonGoesStraightToDeadLetters() {
        DeadLetterPublishingRecoverer recoverer = mock();
        var handler = config.kafkaErrorHandler(recoverer);
        var invalid = assertThrows(JacksonException.class, () -> JsonMapper.builder().build().readTree("{"));
        var failure = new ListenerExecutionFailedException("bad data", invalid);
        assertTrue(handler.handleOne(failure, record, consumer, container));
        verify(recoverer).accept(record, consumer, failure);
    }

    @Test
    void databaseErrorRetriesThreeTimesBeforeRecovery() {
        DeadLetterPublishingRecoverer recoverer = mock();
        var handler = config.kafkaErrorHandler(recoverer);
        var failure = new ListenerExecutionFailedException("database",
                new TransientDataAccessResourceException("temporary error"));
        for (int attempt = 0; attempt < 3; attempt++) {
            assertFalse(handler.handleOne(failure, record, consumer, container));
            verifyNoInteractions(recoverer);
        }
        assertTrue(handler.handleOne(failure, record, consumer, container));
        verify(recoverer).accept(record, consumer, failure);
    }

    @Test
    void failedDltSendDoesNotRecoverSourceRecord() {
        KafkaTemplate<String,String> template = mock();
        var recoverer = config.approvalDeadLetters(template, "source", "source.dlt");
        recoverer.setVerifyPartition(false);
        when(template.send(org.mockito.ArgumentMatchers.<ProducerRecord<String,String>>any())).thenAnswer(call -> {
            ProducerRecord<String,String> sent = call.getArgument(0);
            assertEquals("source.dlt", sent.topic());
            assertEquals(record.partition(), sent.partition());
            assertEquals(record.key(), sent.key());
            assertEquals(record.value(), sent.value());
            assertNotNull(sent.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_OFFSET));
            return CompletableFuture.failedFuture(new IllegalStateException("DLT unavailable"));
        });
        var handler = config.kafkaErrorHandler(recoverer);
        assertFalse(handler.handleOne(new IllegalArgumentException("invalid"), record, consumer, container));
        verify(template).send(org.mockito.ArgumentMatchers.<ProducerRecord<String,String>>any());
    }
}
