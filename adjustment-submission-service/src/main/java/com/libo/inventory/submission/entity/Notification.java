package com.libo.inventory.submission.entity;

import com.libo.inventory.submission.enums.AdjustmentStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Getter
@Entity
@Table(name = "notifications")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Notification {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(length = 36, updatable = false)
    private UUID id;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private Long employeeId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "submission_id", length = 36, nullable = false, unique = true, updatable = false)
    private UUID submissionId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "notification_type", nullable = false, length = 16, updatable = false)
    private AdjustmentStatus type;

    @Column(nullable = false, length = 100, updatable = false)
    private String title;

    @Column(nullable = false, length = 1000, updatable = false)
    private String message;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    // NULL 为未读，读取时记录首次阅读时间。
    @Column(name = "read_at")
    private Instant readAt;

    public Notification(AdjustmentSubmission submission) {
        if (submission.getStatus() != AdjustmentStatus.APPROVED
                && submission.getStatus() != AdjustmentStatus.REJECTED) {
            throw new IllegalArgumentException("仅为已批准或已拒绝的申请创建通知");
        }
        this.employeeId = submission.getEmployeeId();
        this.submissionId = submission.getId();
        this.type = submission.getStatus();
        this.title = type == AdjustmentStatus.APPROVED ? "你的申请已批准" : "你的申请已被拒绝";
        this.message = type == AdjustmentStatus.APPROVED
                ? "申请 " + submissionId + " 已审核通过"
                : "申请 " + submissionId + " 被拒绝，原因：" + submission.getRejectionDescription();
        this.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public void markRead() {
        if (readAt == null) {
            readAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        }
    }
}
