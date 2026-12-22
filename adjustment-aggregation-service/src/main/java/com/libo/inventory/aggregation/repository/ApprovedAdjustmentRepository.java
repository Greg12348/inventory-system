package com.libo.inventory.aggregation.repository;

import com.libo.inventory.common.kafka.event.KafkaEvent;
import com.libo.inventory.common.contracts.kafka.AdjustmentApprovedData;
import com.libo.inventory.common.kafka.consumer.IdempotentHandler;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.UUID;

@Repository
public class ApprovedAdjustmentRepository extends IdempotentHandler<KafkaEvent<AdjustmentApprovedData>> {
    private final JdbcTemplate jdbc;

    public ApprovedAdjustmentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void store(KafkaEvent<AdjustmentApprovedData> event) {
        AdjustmentApprovedData data = event.data();
        if (data.submittedAt().getNano() % 1000 != 0 || data.decidedAt().getNano() % 1000 != 0) {
            throw new IllegalArgumentException("Approval timestamps exceed MySQL microsecond precision");
        }
        insertOnce(event.eventId(), event);
    }

    @Override
    protected void insert(KafkaEvent<AdjustmentApprovedData> event) {
        AdjustmentApprovedData data = event.data();
        jdbc.update("""
                INSERT INTO approved_adjustments
                (event_id, event_version, request_id, operation_id, approval_version,
                 employee_id, manager_id, store_id, product_id, quantity,
                 description, submitted_at, decided_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, event.eventId().toString(), event.eventVersion(), data.requestId().toString(),
                data.operationId().toString(), data.approvalVersion(), data.employeeId(), data.managerId(),
                data.storeId(), data.productId(), data.quantity(),
                data.description(), Timestamp.from(data.submittedAt()), Timestamp.from(data.decidedAt()));
    }

    @Override
    protected boolean isReplay(KafkaEvent<AdjustmentApprovedData> event) {
        // A concurrent insert may have just committed. Never reset an existing batch assignment.
        return jdbc.query("""
                SELECT request_id, operation_id, employee_id, manager_id, store_id, product_id,
                       quantity, description, approval_version, submitted_at, decided_at
                FROM approved_adjustments WHERE event_id=? AND event_version=? FOR SHARE
                """, (rs, row) -> new AdjustmentApprovedData(UUID.fromString(rs.getString("request_id")),
                UUID.fromString(rs.getString("operation_id")), rs.getLong("employee_id"),
                rs.getLong("manager_id"), rs.getLong("store_id"), rs.getLong("product_id"),
                rs.getInt("quantity"),
                rs.getString("description"), "APPROVED", rs.getLong("approval_version"),
                rs.getTimestamp("submitted_at").toInstant(), rs.getTimestamp("decided_at").toInstant()),
                event.eventId().toString(), event.eventVersion()).contains(event.data());
    }
}
