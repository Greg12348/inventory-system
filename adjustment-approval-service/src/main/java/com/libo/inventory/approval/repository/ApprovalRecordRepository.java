package com.libo.inventory.approval.repository;

import com.libo.inventory.common.kafka.outbox.OutboxScheduler.Enqueued;

import com.libo.inventory.common.contracts.kafka.AdjustmentApprovedData;
import com.libo.inventory.approval.kafka.outbox.KafkaOutboxRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ApprovalRecordRepository {
    public record AdjustmentDetails(long employeeId, long productId, String requestType,
                                    int quantity, String description) {}

    public record ApprovalCompleted(UUID eventId) implements Enqueued {}

    private final ApplicationEventPublisher events;
    private final JdbcTemplate jdbc;
    private final KafkaOutboxRepository kafkaOutbox;
    private final String owner = UUID.randomUUID().toString();

    public ApprovalRecordRepository(JdbcTemplate jdbc, KafkaOutboxRepository kafkaOutbox,
                                    ApplicationEventPublisher events) {
        this.events = events;
        this.jdbc = jdbc;
        this.kafkaOutbox = kafkaOutbox;
    }

    // The immutable command lives in the business row. Cleanup never removes its idempotency data.
    public record Operation(UUID id, UUID request, long manager, long store, long approvalVersion,
                            String decision, String reason, Instant submittedAt, Instant decidedAt,
                            String process, String task, long version, int retries, boolean invalidating) {}

    public enum Outcome {
        SUCCESS("COMPLETED"), FAILED("FAILED"), WAITING_AUTH("PROCESSING"),
        RETRY("PROCESSING"), MANUAL_REVIEW("MANUAL_REVIEW");
        final String process;
        Outcome(String process) { this.process = process; }
    }

    private static final String SELECT = """
            SELECT r.*, t.task_status, t.version, t.retry_count, t.invalidating
              FROM approval_records r LEFT JOIN outbox_tasks t ON r.operation_id=t.operation_id
             WHERE r.operation_id IS NOT NULL AND
            """;

    private Operation map(ResultSet rs, int index) throws SQLException {
        Timestamp at = rs.getTimestamp("decided_at");
        return new Operation(UUID.fromString(rs.getString("operation_id")),
                UUID.fromString(rs.getString("request_id")), rs.getLong("manager_id"), rs.getLong("store_id"),
                rs.getLong("approval_version"), rs.getString("decision"), rs.getString("reason"),
                rs.getTimestamp("submitted_at").toInstant(), at == null ? null : at.toInstant(),
                rs.getString("process_status"), rs.getString("task_status"), rs.getLong("version"),
                rs.getInt("retry_count"), rs.getBoolean("invalidating"));
    }

    public Optional<Operation> find(UUID id) {
        return jdbc.query(SELECT + "r.operation_id=?", this::map, id.toString()).stream().findFirst();
    }

    public Optional<Operation> byKey(long manager, String key) {
        return jdbc.query(SELECT + "r.manager_id=? AND r.client_key=?", this::map, manager, key)
                .stream().findFirst();
    }

    @Transactional
    public void create(UUID id, String key, UUID request, long manager, long store, long approvalVersion,
                       Instant submittedAt, String decision, String reason, AdjustmentDetails details) {
        jdbc.update("""
                INSERT INTO approval_records
                  (id, operation_id, client_key, request_id, manager_id, store_id, approval_version,
                   submitted_at, decision, reason, employee_id, product_id, request_type, quantity,
                   description, process_status, created_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'PROCESSING',NOW(6))
                """, UUID.randomUUID().toString(), id.toString(), key, request.toString(), manager, store,
                approvalVersion, Timestamp.from(submittedAt), decision, reason,
                details.employeeId(), details.productId(), details.requestType(), details.quantity(),
                details.description());
        jdbc.update("""
                INSERT INTO outbox_tasks (operation_id, task_status, next_retry_at)
                VALUES (?,'PENDING',TIMESTAMPADD(SECOND,30,NOW(6)))
                """, id.toString());
    }

    private static final String DUE = """
            ((task_status IN ('PENDING','RETRY','WAITING_AUTH') AND next_retry_at<=NOW(6))
              OR (task_status='EXECUTING' AND locked_until<=NOW(6)))
            """;

    public List<UUID> due() {
        return jdbc.queryForList("SELECT operation_id FROM outbox_tasks WHERE " + DUE
                + " ORDER BY COALESCE(locked_until,next_retry_at) LIMIT 50", String.class)
                .stream().map(UUID::fromString).toList();
    }

    public enum Claim { FIRST, CHECK, RESUME }

    @Transactional
    public Optional<Operation> claim(UUID id, Claim mode, long expectedVersion) {
        String condition = switch (mode) {
            case FIRST -> "task_status='PENDING' AND version=0";
            case CHECK -> DUE;
            case RESUME -> "task_status='WAITING_AUTH' AND version=?";
        };
        Object[] args = mode == Claim.RESUME ? new Object[]{owner, id.toString(), expectedVersion}
                : new Object[]{owner, id.toString()};
        int changed = jdbc.update("""
                UPDATE outbox_tasks SET task_status='EXECUTING', locked_by=?,
                    locked_until=TIMESTAMPADD(SECOND,30,NOW(6)), version=version+1
                WHERE operation_id=? AND invalidating=FALSE AND
                """ + condition, args);
        return changed == 1 ? find(id) : Optional.empty();
    }

    public List<Operation> waiting(long manager, long store) {
        return jdbc.query(SELECT + """
                r.manager_id=? AND r.store_id=? AND t.task_status='WAITING_AUTH'
                ORDER BY t.updated_at, r.operation_id LIMIT 20
                """, this::map, manager, store);
    }

    // Freeze before the remote call. A repeated administrative request keeps the same snapshot.
    @Transactional
    public Operation freeze(UUID id) {
        int updated = jdbc.update("""
                UPDATE outbox_tasks SET task_status='MANUAL_REVIEW', invalidating=TRUE,
                    version=version+1, locked_by=NULL, locked_until=NULL, next_retry_at=NULL
                WHERE operation_id=? AND task_status NOT IN ('SUCCESS','FAILED') AND invalidating=FALSE
                """, id.toString());
        if (updated == 1) {
            jdbc.update("UPDATE approval_records SET process_status='MANUAL_REVIEW' WHERE operation_id=?",
                    id.toString());
        }
        return find(id).orElseThrow();
    }

    @Transactional
    public boolean finish(Operation op, Outcome outcome, Instant decidedAt, String error) {
        String guard = op.invalidating()
                ? "invalidating=TRUE AND task_status='MANUAL_REVIEW'"
                : "task_status='EXECUTING' AND locked_by=? AND locked_until>NOW(6)";
        boolean retry = outcome == Outcome.RETRY;
        boolean waiting = outcome == Outcome.WAITING_AUTH;
        boolean terminal = outcome == Outcome.SUCCESS || outcome == Outcome.FAILED;
        int delay = waiting ? 300 : Math.min(900, 10 << Math.min(op.retries(), 7));
        String sql = """
                UPDATE outbox_tasks SET task_status=?, version=version+1,
                    locked_by=NULL, locked_until=NULL, last_error=?, retry_count=?,
                    next_retry_at=CASE WHEN ? THEN TIMESTAMPADD(SECOND,?,NOW(6)) END,
                    finished_at=CASE WHEN ? THEN NOW(6) END, invalidating=FALSE
                WHERE operation_id=? AND version=? AND
                """ + guard;
        var args = new java.util.ArrayList<Object>();
        java.util.Collections.addAll(args, outcome.name(), error, retry ? op.retries()+1 : 0,
                retry || waiting, delay, terminal, op.id().toString(), op.version());
        if (!op.invalidating()) {
            args.add(owner);
        }
        if (jdbc.update(sql, args.toArray()) != 1) {
            return false;
        }
        if (jdbc.update("""
                UPDATE approval_records SET process_status=?, decided_at=?, updated_at=NOW(6)
                WHERE operation_id=? AND process_status IN ('PROCESSING','MANUAL_REVIEW')
                """, outcome.process, decidedAt == null ? null : Timestamp.from(decidedAt),
                op.id().toString()) != 1) {
            throw new IllegalStateException("Approval record changed during task completion");
        }
        // Direct responses and reconciliation share this guarded transition.
        if (outcome == Outcome.SUCCESS && "APPROVED".equals(op.decision())) {
            UUID eventId = kafkaOutbox.save(approvedSnapshot(op.id()));
            events.publishEvent(new ApprovalCompleted(eventId));
        }
        return true;
    }

    private AdjustmentApprovedData approvedSnapshot(UUID operationId) {
        // Never substitute zeroes for missing pre-v3 snapshot fields.
        return jdbc.queryForObject("""
                SELECT request_id, employee_id, manager_id, store_id, product_id,
                       quantity, description, decision, approval_version, submitted_at, decided_at
                FROM approval_records
                WHERE operation_id=? AND decision='APPROVED' AND process_status='COMPLETED'
                  AND employee_id > 0 AND product_id > 0 AND quantity > 0
                  AND description IS NOT NULL AND decided_at IS NOT NULL
                """, (rs, n) -> new AdjustmentApprovedData(
                UUID.fromString(rs.getString("request_id")), operationId,
                rs.getLong("employee_id"), rs.getLong("manager_id"), rs.getLong("store_id"),
                rs.getLong("product_id"), rs.getInt("quantity"),
                rs.getString("description"), rs.getString("decision"), rs.getLong("approval_version"),
                rs.getTimestamp("submitted_at").toInstant(), rs.getTimestamp("decided_at").toInstant()),
                operationId.toString());
    }

    @Transactional
    public int clean(int successDays, int failureDays) {
        return jdbc.update("""
                DELETE FROM outbox_tasks
                WHERE ((task_status='SUCCESS' AND finished_at<TIMESTAMPADD(DAY,?,NOW(6)))
                    OR (task_status='FAILED' AND finished_at<TIMESTAMPADD(DAY,?,NOW(6))))
                AND EXISTS (SELECT 1 FROM approval_records r WHERE r.operation_id=outbox_tasks.operation_id
                    AND ((r.process_status='COMPLETED' AND outbox_tasks.task_status='SUCCESS')
                      OR (r.process_status='FAILED' AND outbox_tasks.task_status='FAILED')))
                ORDER BY finished_at LIMIT 500
                """, -successDays, -failureDays);
    }
}
