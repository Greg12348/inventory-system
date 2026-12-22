package com.libo.inventory.common.contracts.kafka;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record AdjustmentApprovedData(
        UUID requestId, UUID operationId, long employeeId, long managerId,
        long storeId, long productId, int quantity,
        String description, String status, @JsonProperty(required = true) Long approvalVersion,
        Instant submittedAt, Instant decidedAt) {
    public static final String EVENT_TYPE = "ADJUSTMENT_APPROVED";
    public static final int EVENT_VERSION = 2;

    public AdjustmentApprovedData {
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(operationId, "operationId");
        Objects.requireNonNull(submittedAt, "submittedAt");
        Objects.requireNonNull(decidedAt, "decidedAt");
        if (!"APPROVED".equals(status) || approvalVersion == null || approvalVersion < 0) {
            throw new IllegalArgumentException("Expected APPROVED with a nonnegative approvalVersion");
        }
        if (employeeId <= 0 || managerId <= 0 || storeId <= 0 || productId <= 0 || quantity <= 0) {
            throw new IllegalArgumentException("Employee, manager, store, product and quantity must be positive");
        }
        if (description == null || description.isBlank() || description.length() > 500) {
            throw new IllegalArgumentException("Invalid adjustment description");
        }
    }
}
