package com.libo.inventory.submission.dto;

import com.libo.inventory.submission.enums.AdjustmentStatus;
import lombok.Value;

import java.time.Instant;
import java.util.UUID;

@Value
public class NotificationResponse {
    UUID notificationId;
    Long employeeId;
    UUID submissionId;
    AdjustmentStatus type;
    String title;
    String message;
    Instant createdAt;
    Instant readAt;
    boolean read;
}
