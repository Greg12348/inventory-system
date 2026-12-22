package com.libo.inventory.common.kafka.delivery;

import com.libo.inventory.common.kafka.consumer.ConflictingEventException;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import tools.jackson.core.JacksonException;

import java.util.Map;

public final class DeadLetterHandlers {
    private static final Logger log = LoggerFactory.getLogger(DeadLetterHandlers.class);

    private DeadLetterHandlers() {}

    public static DeadLetterPublishingRecoverer recoverer(KafkaTemplate<String, String> template,
                                                         String source, String destination) {
        if (destination.isBlank() || destination.equals(source)) {
            throw new IllegalArgumentException("Expected a separate dead-letter topic");
        }
        var recoverer = new DeadLetterPublishingRecoverer(template,
                (record, error) -> new TopicPartition(destination, record.partition()));
        // A failed DLT write must propagate to the error handler so the source offset stays pending.
        recoverer.setFailIfSendResultIsError(true);
        recoverer.setThrowIfNoDestinationReturned(true);
        return recoverer;
    }

    public static DefaultErrorHandler forJsonEvents(DeadLetterPublishingRecoverer recoverer, String eventName) {
        return retryThenRecover(recoverer, eventName, Map.of(
                JacksonException.class, false,
                IllegalArgumentException.class, false,
                ConflictingEventException.class, false));
    }

    public static DefaultErrorHandler retryThenRecover(DeadLetterPublishingRecoverer recoverer, String eventName,
            Map<Class<? extends Throwable>, Boolean> classifications) {
        var delays = new ExponentialBackOffWithMaxRetries(3);
        delays.setInitialInterval(1000);
        delays.setMultiplier(2);
        delays.setMaxInterval(4000);
        var handler = new DefaultErrorHandler(recoverer, delays);
        handler.setClassifications(classifications, true);
        handler.setResetStateOnExceptionChange(false);
        handler.setRetryListeners((record, failure, attempt) ->
                log.warn("{} delivery failed topic={} partition={} offset={} attempt={} cause={}",
                        eventName, record.topic(), record.partition(), record.offset(), attempt,
                        failure.getClass().getSimpleName()));
        handler.setAckAfterHandle(true);
        return handler;
    }
}
