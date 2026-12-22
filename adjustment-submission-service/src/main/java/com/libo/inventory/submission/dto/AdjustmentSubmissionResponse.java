package com.libo.inventory.submission.dto;

import com.libo.inventory.submission.enums.AdjustmentStatus;
import lombok.Data;
import com.libo.inventory.common.contracts.SubmissionImageInfo;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

/** 本地数据库保存成功后返回的申请信息。 */
@Data
public class AdjustmentSubmissionResponse {
    private UUID requestId;
    private Long storeId;
    private AdjustmentStatus status;
    private Instant submittedAt;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String rejectionDescription;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private UUID operationId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long managerId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Instant decidedAt;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long approvalVersion;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long employeeId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long productId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String requestType;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer quantity;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String description;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private List<SubmissionImageInfo> images;
}
