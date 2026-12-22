package com.libo.inventory.common.kafka.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

public final class OutboxDispatcher {
    private static final Logger log = LoggerFactory.getLogger(OutboxDispatcher.class);
    private final JdbcKafkaOutbox records;
    private final Function<KafkaOutboxEvent, Future<?>> publisher;
    private final int batchSize, leaseSeconds, maxRetries, initialDelay, maxDelay;
    private final int deliveryTimeoutMs;

    public OutboxDispatcher(JdbcKafkaOutbox records, Function<KafkaOutboxEvent, Future<?>> publisher,
                            int batchSize, int leaseSeconds, int maxRetries, int initialDelay, int maxDelay,
                            int deliveryTimeoutMs, int maxBlockMs) {
        if (batchSize < 1 || maxRetries < 0 || initialDelay < 1 || maxDelay < initialDelay) {
            throw new IllegalArgumentException("Invalid outbox batch size or retry settings");
        }
        if (deliveryTimeoutMs <= 0 || maxBlockMs < 0 || leaseSeconds * 1000L <= (long) maxBlockMs + deliveryTimeoutMs) {
            throw new IllegalArgumentException("Outbox lease must exceed block + delivery timeout");
        }
        this.deliveryTimeoutMs = deliveryTimeoutMs;
        this.records = records;
        this.publisher = publisher;
        this.batchSize = batchSize;
        this.leaseSeconds = leaseSeconds;
        this.maxRetries = maxRetries;
        this.initialDelay = initialDelay;
        this.maxDelay = maxDelay;
    }

    public void dispatch() {
        for (String id : records.due(batchSize)) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            try {
                dispatchOne(id);
            } catch (DataAccessException ex) {
                // An ACK may already have arrived. Recover via the lease if the write did not commit.
                log.error("Outbox database failure for event {}", id, ex);
                return;
            }
        }
    }

    public void dispatchOne(String id) {
        records.claim(id, leaseSeconds).ifPresent(this::deliver);
    }

    private void deliver(KafkaOutboxEvent event) {
        try {
            publisher.apply(event).get(deliveryTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return;
        } catch (ExecutionException | TimeoutException | RuntimeException ex) {
            Throwable cause = ex instanceof ExecutionException ? ex.getCause() : ex;
            String error = cause.getClass().getSimpleName();
            Integer delay = event.retryCount() >= maxRetries ? null : backoff(event.retryCount());
            if (!records.markFailure(event, error, delay)) {
                log.warn("Lost lease after send failure for {}", event.eventId());
            } else if (delay == null) {
                // TODO: Route the event to manual review when automatic retries are exhausted.
                log.error("Kafka event {} exhausted retries: {}", event.eventId(), error);
            } else {
                log.warn("Retry Kafka event {} in {}s: {}", event.eventId(), delay, error);
            }
            return;
        }
        if (records.markSent(event)) {
            log.info("Kafka acknowledged event {}", event.eventId());
        } else {
            log.warn("Lost lease after Kafka acknowledged event {}", event.eventId());
        }
    }

    private int backoff(int retries) {
        return (int) Math.min(maxDelay, (long) initialDelay << Math.min(retries, 31));
    }
}
