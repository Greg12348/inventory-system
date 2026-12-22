package com.libo.inventory.aggregation.batch;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import com.libo.inventory.common.contracts.kafka.AdjustmentAggregatedData;
import com.libo.inventory.aggregation.kafka.outbox.KafkaOutboxRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class NightlyBatchService {
    private final KafkaOutboxRepository outbox;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ZoneId zone;
    private final AdjustmentAggregator aggregator;

    NightlyBatchService(JdbcTemplate jdbc, PlatformTransactionManager manager, AdjustmentAggregator aggregator,
                        KafkaOutboxRepository outbox, @Value("${aggregation.batch.zone}") ZoneId zone) {
        this.outbox = outbox;
        this.jdbc = jdbc;
        this.aggregator = aggregator;
        this.zone = zone;
        transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    void runThrough(LocalDate target) {
        LocalDate first = jdbc.queryForObject("""
                SELECT COALESCE(MIN(CASE WHEN status <> 'COMPLETED' THEN business_date END),
                                DATE_ADD(MAX(business_date), INTERVAL 1 DAY), ?)
                FROM aggregation_batches WHERE business_date <= ?
                """, LocalDate.class, target, target);
        for (var date = first; !date.isAfter(target); date = date.plusDays(1)) {
            runDay(date);
        }
    }

    private void runDay(LocalDate date) {
        // Persist the identity before processing so a crash leaves a recoverable row.
        transaction.executeWithoutResult(tx -> jdbc.update("""
                INSERT INTO aggregation_batches(batch_id, business_date, cutoff_at) VALUES (?,?,?)
                ON DUPLICATE KEY UPDATE business_date=business_date
                """, UUID.randomUUID().toString(), date,
                Timestamp.from(date.plusDays(1).atStartOfDay(zone).toInstant())));
        try {
            transaction.executeWithoutResult(tx -> processLocked(date));
        } catch (RuntimeException failure) {
            try {
                transaction.executeWithoutResult(tx -> jdbc.update("""
                        UPDATE aggregation_batches SET status='FAILED', finished_at=NOW(6), last_error=?
                        WHERE business_date=? AND status <> 'COMPLETED'
                        """, failure.getClass().getSimpleName(), date));
            } catch (RuntimeException recordingFailure) {
                failure.addSuppressed(recordingFailure);
            }
            throw failure;
        }
    }

    private record Batch(String id, Timestamp cutoff, String status) {}

    private void processLocked(LocalDate date) {
        var batch = jdbc.queryForObject("""
                SELECT batch_id, cutoff_at, status FROM aggregation_batches
                WHERE business_date=? FOR UPDATE
                """, (rs, row) -> new Batch(rs.getString(1), rs.getTimestamp(2), rs.getString(3)), date);
        if ("COMPLETED".equals(batch.status())) {
            return;
        }
        if ("FAILED".equals(batch.status())) {
            jdbc.update("""
                    UPDATE aggregation_batches SET status='PROCESSING', finished_at=NULL, last_error=NULL
                    WHERE batch_id=?
                    """, batch.id());
        }
        var summaries = aggregator.claimAndSummarize(batch.id(), batch.cutoff());
        long records = summaries.stream().mapToLong(AdjustmentAggregator.Summary::adjustmentCount).sum();
        for (var summary : summaries) {
            outbox.save(new AdjustmentAggregatedData(UUID.fromString(batch.id()), date,
                    summary.storeId(), summary.productId(), summary.totalQuantity(), summary.adjustmentCount()));
        }
        jdbc.update("""
                UPDATE aggregation_batches SET status='COMPLETED', record_count=?, finished_at=NOW(6)
                WHERE batch_id=?
                """, records, batch.id());
    }
}
