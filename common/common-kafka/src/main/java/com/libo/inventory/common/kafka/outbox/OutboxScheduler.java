package com.libo.inventory.common.kafka.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

public abstract class OutboxScheduler implements DisposableBean {
    /** Implement on a local transaction event to opt into immediate delivery. */
    public interface Enqueued {
        UUID eventId();
    }

    private static final Logger log = LoggerFactory.getLogger(OutboxScheduler.class);
    private final ThreadPoolExecutor immediate;
    private final OutboxDispatcher dispatcher;

    @Value("${kafka.outbox.immediate-enabled:true}")
    private boolean immediateEnabled = true;

    protected OutboxScheduler(JdbcKafkaOutbox records, Function<KafkaOutboxEvent, Future<?>> publisher,
            int batchSize, int leaseSeconds, int maxRetries, int initialDelay, int maxDelay,
            int deliveryTimeoutMs, int maxBlockMs) {
        dispatcher = new OutboxDispatcher(records, publisher, batchSize, leaseSeconds,
                maxRetries, initialDelay, maxDelay, deliveryTimeoutMs, maxBlockMs);
        immediate = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(batchSize), Thread.ofPlatform().name("kafka-outbox-", 0).factory());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onEnqueued(Enqueued event) {
        if (!immediateEnabled) {
            return;
        }
        // Use a separate thread so claim starts a fresh transaction and Kafka cannot block the API.
        try {
            immediate.execute(() -> {
                try {
                    dispatcher.dispatchOne(event.eventId().toString());
                } catch (RuntimeException ex) {
                    log.error("Immediate dispatch failed for {}, leaving recovery to polling", event.eventId(), ex);
                }
            });
        } catch (RejectedExecutionException ex) {
            log.warn("Immediate dispatch unavailable for {}, leaving delivery to polling", event.eventId());
        }
    }

    @Override
    public void destroy() {
        immediate.shutdownNow();
    }

    @Scheduled(fixedDelayString = "${kafka.outbox.interval-ms}")
    public void dispatch() {
        dispatcher.dispatch();
    }
}
