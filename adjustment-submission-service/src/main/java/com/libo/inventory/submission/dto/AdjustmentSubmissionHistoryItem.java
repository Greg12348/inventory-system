package com.libo.inventory.submission.dto;

import com.libo.inventory.submission.enums.AdjustmentStatus;
import com.libo.inventory.submission.enums.AdjustmentType;
import lombok.Value;
import lombok.With;
import lombok.AllArgsConstructor;
import com.libo.inventory.common.contracts.SubmissionImageInfo;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

@Value
@AllArgsConstructor
public class AdjustmentSubmissionHistoryItem {
    UUID requestId;
    Long employeeId;
    Long storeId;
    Long productId;
    AdjustmentType requestType;
    Integer quantity;
    String description;
    AdjustmentStatus status;
    Instant submittedAt;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String rejectionDescription;
    @With
    @JsonInclude(JsonInclude.Include.NON_NULL)
    List<SubmissionImageInfo> images;

    public AdjustmentSubmissionHistoryItem(UUID requestId, Long employeeId, Long storeId, Long productId,
            AdjustmentType requestType, Integer quantity, String description, AdjustmentStatus status,
            Instant submittedAt, String rejectionDescription) {
        this(requestId, employeeId, storeId, productId, requestType, quantity, description, status,
                submittedAt, rejectionDescription, null);
    }
}
