package com.libo.inventory.submission.service;

import com.libo.inventory.submission.dto.AdjustmentSubmissionRequest;
import com.libo.inventory.submission.dto.AdjustmentSubmissionResponse;
import com.libo.inventory.common.web.PageResponse;
import com.libo.inventory.submission.dto.AdjustmentSubmissionHistoryItem;

import java.time.Instant;
import com.libo.inventory.submission.enums.AdjustmentStatus;
import java.util.UUID;

public interface AdjustmentSubmissionService {
    AdjustmentSubmissionHistoryItem getById(UUID requestId);
    /**
     * 保存待审申请并返回本地数据库中记录的申请信息。
     * 提交申请时无需查询门店商品或库存数量。
     * 当前员工 ID 来自已验证的登录身份。
     */
    AdjustmentSubmissionResponse submit(AdjustmentSubmissionRequest request);

    PageResponse<AdjustmentSubmissionHistoryItem> listByEmployeeId(Long employeeId, AdjustmentStatus status,
                                            Instant from, Instant to, int page, int size);
    PageResponse<AdjustmentSubmissionHistoryItem> listPending(Long storeId, int page, int size);
    AdjustmentSubmissionResponse cancel(UUID requestId, Long employeeId);
    AdjustmentSubmissionResponse approve(UUID requestId, UUID operationId, long version);
    AdjustmentSubmissionResponse reject(UUID requestId, String description, UUID operationId, long version);
    AdjustmentSubmissionResponse snapshot(UUID requestId, boolean includeImages);
    AdjustmentSubmissionResponse inspect(UUID requestId, UUID operationId);
    AdjustmentSubmissionResponse invalidate(UUID requestId, UUID operationId, long expectedVersion);
}
