package com.libo.inventory.submission.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Getter
@Entity
@Table(name = "submission_images")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SubmissionImage {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(length = 36, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "submission_id", nullable = false, updatable = false)
    private AdjustmentSubmission submission;

    @JdbcTypeCode(SqlTypes.TINYINT)
    @Column(name = "display_order", nullable = false, updatable = false, columnDefinition = "TINYINT UNSIGNED")
    private Integer displayOrder;

    @Column(name = "object_key", nullable = false, length = 1024, updatable = false)
    private byte[] objectKey;

    @Column(name = "file_name", nullable = false, length = 255, updatable = false)
    private String fileName;

    @Column(name = "content_type", nullable = false, length = 32, updatable = false)
    private String contentType;

    @Column(name = "file_size", nullable = false, updatable = false)
    private long fileSize;

    @Column(name = "uploaded_at", nullable = false, updatable = false)
    private Instant uploadedAt;

    public SubmissionImage(AdjustmentSubmission submission, int position, String objectKey, String fileName,
                           String contentType, long fileSize) {
        if (position < 1 || position > 5) {
            throw new IllegalArgumentException("Image position must be between 1 and 5");
        }
        this.submission = java.util.Objects.requireNonNull(submission);
        this.displayOrder = position;
        this.objectKey = objectKey.getBytes(StandardCharsets.UTF_8);
        this.fileName = fileName;
        this.contentType = contentType;
        this.fileSize = fileSize;
        this.uploadedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public String getObjectKey() {
        return new String(objectKey, StandardCharsets.UTF_8);
    }
}
