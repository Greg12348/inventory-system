package com.libo.inventory.submission.repository;

import com.libo.inventory.submission.entity.AdjustmentSubmission;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import com.libo.inventory.submission.enums.AdjustmentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import java.util.Optional;

import java.util.UUID;

public interface AdjustmentSubmissionRepository extends JpaRepository<AdjustmentSubmission, UUID>,
        JpaSpecificationExecutor<AdjustmentSubmission> {
    // 在事务中锁定申请，避免两个审批请求同时处理同一条记录。
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<AdjustmentSubmission> findSubmissionById(UUID id);
    boolean existsByOperationIdAndIdNot(UUID operationId, UUID id);

    Page<AdjustmentSubmission> findByStatusAndStoreIdIn(AdjustmentStatus status,
                                                       java.util.Set<Long> storeIds, Pageable pageable);
}
