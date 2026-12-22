package com.libo.inventory.submission.entity;

import com.libo.inventory.submission.enums.AdjustmentStatus;
import com.libo.inventory.submission.enums.AdjustmentType;
import com.libo.inventory.submission.exception.SubmissionAlreadyProcessedException;
import com.libo.inventory.submission.exception.InvalidRejectionDescriptionException;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Getter
@Entity
@Table(name = "adjustment_submissions")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdjustmentSubmission {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(length = 36, updatable = false)
    private UUID id;

    @Column(name = "employee_id", nullable = false)
    private Long employeeId;
    @Column(name = "store_id", nullable = false)
    private Long storeId;
    @Column(name = "product_id", nullable = false)
    private Long productId;
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "request_type", nullable = false, length = 16)
    private AdjustmentType requestType;
    @Column(nullable = false)
    private Integer quantity;
    @Column(nullable = false, length = 500)
    private String description;
    @Column(name = "rejection_description", length = 500)
    private String rejectionDescription;
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 16)
    private AdjustmentStatus status;
    @Column(name = "submitted_at", nullable = false, updatable = false)
    private Instant submittedAt;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "operation_id", length = 36, unique = true)
    private UUID operationId;
    @Column(name = "manager_id")
    private Long managerId;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "approval_version", nullable = false)
    private long approvalVersion;

    public void invalidate(long expected) {
        if (status == AdjustmentStatus.PENDING && expected == approvalVersion) {
            approvalVersion = Math.incrementExact(approvalVersion);
        }
    }

    public boolean apply(UUID operation, long version, long manager, AdjustmentStatus decision, String reason) {
        if (version != approvalVersion || operation == null) {
            throw new SubmissionAlreadyProcessedException(status);
        }
        if (operation.equals(operationId) && managerId != null && managerId == manager
                && status == decision && java.util.Objects.equals(reason, rejectionDescription)) {
            return false;
        }
        if (decision == AdjustmentStatus.APPROVED) {
            approve();
        } else if (decision == AdjustmentStatus.REJECTED) {
            reject(reason);
        } else {
            throw new IllegalArgumentException("Invalid decision");
        }
        operationId = operation;
        managerId = manager;
        decidedAt = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        return true;
    }

    public AdjustmentSubmission(Long employeeId, Long storeId, Long productId,
                                AdjustmentType requestType, Integer quantity,
                                String description, Instant submittedAt) {
        this.employeeId = employeeId;
        this.storeId = storeId;
        this.productId = productId;
        this.requestType = requestType;
        this.quantity = quantity;
        this.description = description;
        this.status = AdjustmentStatus.PENDING;
        this.submittedAt = submittedAt;
    }

    public void cancel() {
        decide(AdjustmentStatus.CANCELLED);
    }

    public void approve() {
        decide(AdjustmentStatus.APPROVED);
    }

    public void reject(String description) {
        if (description == null || description.isBlank() || description.length() > 500) {
            throw new InvalidRejectionDescriptionException();
        }
        decide(AdjustmentStatus.REJECTED);
        this.rejectionDescription = description.strip();
    }

    private void decide(AdjustmentStatus decision) {
        if (status != AdjustmentStatus.PENDING) {
            throw new SubmissionAlreadyProcessedException(status);
        }
        status = decision;
    }
}
