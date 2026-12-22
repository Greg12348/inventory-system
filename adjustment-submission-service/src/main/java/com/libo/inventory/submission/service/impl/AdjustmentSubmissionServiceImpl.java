package com.libo.inventory.submission.service.impl;

import com.libo.inventory.common.web.SpringDataPages;
import com.libo.inventory.common.web.Pagination;
import com.libo.inventory.common.contracts.SubmissionImageInfo;
import com.libo.inventory.submission.repository.SubmissionImageRepository;
import org.springframework.beans.factory.annotation.Autowired;
import java.util.List;
import com.libo.inventory.submission.security.CurrentEmployee;
import com.libo.inventory.submission.security.ApprovalAccess;
import com.libo.inventory.submission.dto.AdjustmentSubmissionRequest;
import com.libo.inventory.submission.dto.AdjustmentSubmissionResponse;
import com.libo.inventory.submission.dto.AdjustmentSubmissionHistoryItem;
import com.libo.inventory.common.web.PageResponse;
import com.libo.inventory.submission.enums.AdjustmentStatus;
import com.libo.inventory.submission.exception.SubmissionNotFoundException;
import com.libo.inventory.submission.exception.InvalidHistoryQueryException;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import com.libo.inventory.submission.entity.AdjustmentSubmission;
import com.libo.inventory.submission.entity.Notification;
import com.libo.inventory.submission.repository.NotificationRepository;
import com.libo.inventory.submission.repository.AdjustmentSubmissionRepository;
import com.libo.inventory.submission.service.AdjustmentSubmissionService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.access.prepost.PreAuthorize;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdjustmentSubmissionServiceImpl implements AdjustmentSubmissionService {
    private final AdjustmentSubmissionRepository submissionRepository;
    private final NotificationRepository notificationRepository;

    private SubmissionImageRepository imageRepository;

    @Autowired(required = false)
    void setImageRepository(SubmissionImageRepository imageRepository) {
        this.imageRepository = imageRepository;
    }

    private List<SubmissionImageInfo> imageMetadata(UUID id) {
        if (imageRepository == null) {
            return List.of();
        }
        // TODO: Generate short-lived S3 read links here after the caller's access check.
        return imageRepository.findBySubmission_IdOrderByDisplayOrderAsc(id).stream()
                .map(image -> new SubmissionImageInfo(image.getId(), image.getFileName(),
                        image.getContentType(), image.getFileSize(), image.getDisplayOrder()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public AdjustmentSubmissionHistoryItem getById(UUID requestId) {
        // 详情使用普通只读查询，审批时才需要悲观写锁。
        CurrentEmployee.require();
        return submissionRepository.findById(requestId)
                .filter(submission -> CurrentEmployee.id().equals(submission.getEmployeeId()))
                .map(row -> historyItem(row).withImages(imageMetadata(requestId)))
                .orElseThrow(() -> new SubmissionNotFoundException(requestId));
    }

    @Override
    public AdjustmentSubmissionResponse submit(AdjustmentSubmissionRequest request) {
        CurrentEmployee.requireStore(request.getStoreId());
        AdjustmentSubmission saved = submissionRepository.save(new AdjustmentSubmission(
                CurrentEmployee.id(), request.getStoreId(), request.getProductId(),
                request.getRequestType(), request.getQuantity(), request.getDescription(),
                Instant.now().truncatedTo(ChronoUnit.MICROS)));

        return response(saved);
    }

    @Override
    @Transactional
    @PreAuthorize("hasAuthority('" + ApprovalAccess.APPROVE + "')")
    public AdjustmentSubmissionResponse approve(UUID requestId, UUID operationId, long version) {
        return decide(requestId, operationId, version, ApprovalAccess.APPROVE, AdjustmentStatus.APPROVED, null);
    }

    @Override
    @Transactional
    @PreAuthorize("hasAuthority('" + ApprovalAccess.REJECT + "')")
    public AdjustmentSubmissionResponse reject(UUID requestId, String description, UUID operationId, long version) {
        return decide(requestId, operationId, version, ApprovalAccess.REJECT, AdjustmentStatus.REJECTED,
                description == null ? null : description.strip());
    }

    private AdjustmentSubmissionResponse decide(UUID id, UUID op, long version, String scope,
                                                 AdjustmentStatus decision, String reason) {
        var row = findForDecision(id);
        ApprovalAccess.authorizedStores(scope, row.getStoreId());
        if (submissionRepository.existsByOperationIdAndIdNot(op, id)) {
            throw new org.springframework.dao.DuplicateKeyException("Operation already assigned");
        }
        if (row.apply(op, version, ApprovalAccess.managerId(), decision, reason)) {
            notificationRepository.save(new Notification(row));
        }
        return evidence(row, op);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('" + ApprovalAccess.READ_PENDING + "')")
    public AdjustmentSubmissionResponse snapshot(UUID id, boolean includeImages) {
        var row = read(id);
        ApprovalAccess.pendingStores(row.getStoreId());
        var result = evidence(row, null);
        if (includeImages) {
            result.setImages(imageMetadata(id));
        }
        result.setOperationId(null);
        if (row.getStatus() == AdjustmentStatus.PENDING) {
            result.setEmployeeId(row.getEmployeeId());
            result.setProductId(row.getProductId());
            result.setRequestType(row.getRequestType().name());
            result.setQuantity(row.getQuantity());
            result.setDescription(row.getDescription());
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('" + ApprovalAccess.READ_OPERATION + "')")
    public AdjustmentSubmissionResponse inspect(UUID id, UUID op) {
        return evidence(read(id), op);
    }

    @Override
    @Transactional
    @PreAuthorize("hasAuthority('" + ApprovalAccess.INVALIDATE + "')")
    public AdjustmentSubmissionResponse invalidate(UUID id, UUID op, long expectedVersion) {
        var row = findForDecision(id);
        row.invalidate(expectedVersion);
        return evidence(row, op);
    }

    private AdjustmentSubmission read(UUID id) {
        return submissionRepository.findById(id).orElseThrow(() -> new SubmissionNotFoundException(id));
    }

    private AdjustmentSubmissionResponse evidence(AdjustmentSubmission row, UUID op) {
        var result = response(row);
        result.setApprovalVersion(row.getApprovalVersion());
        result.setOperationId(row.getOperationId());
        if (op != null && op.equals(row.getOperationId())) {
            result.setManagerId(row.getManagerId());
            result.setDecidedAt(row.getDecidedAt());
        } else {
            result.setRejectionDescription(null);
        }
        return result;
    }

    @Override
    @Transactional
    public AdjustmentSubmissionResponse cancel(UUID requestId, Long employeeId) {
        if (employeeId == null || employeeId <= 0) {
            throw new InvalidHistoryQueryException("employeeId 必须大于 0");
        }
        // 与审批、拒绝共用写锁；获得锁后再检查归属和状态。
        CurrentEmployee.requireSelf(employeeId);
        AdjustmentSubmission submission = findForDecision(requestId);
        if (!employeeId.equals(submission.getEmployeeId())) {
            // 不向其他员工暴露申请是否存在及当前状态。
            throw new SubmissionNotFoundException(requestId);
        }
        submission.cancel();
        return response(submission);
    }

    private AdjustmentSubmission findForDecision(UUID requestId) {
        return submissionRepository.findSubmissionById(requestId)
                .orElseThrow(() -> new SubmissionNotFoundException(requestId));
    }

    private AdjustmentSubmissionResponse response(AdjustmentSubmission submission) {
        AdjustmentSubmissionResponse response = new AdjustmentSubmissionResponse();
        response.setRequestId(submission.getId());
        response.setStoreId(submission.getStoreId());
        response.setStatus(submission.getStatus());
        response.setSubmittedAt(submission.getSubmittedAt());
        response.setRejectionDescription(submission.getRejectionDescription());
        return response;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<AdjustmentSubmissionHistoryItem> listByEmployeeId(Long employeeId, AdjustmentStatus status,
                                                   Instant from, Instant to, int page, int size) {
        if (employeeId == null || employeeId <= 0 || !Pagination.isValid(page, size)) {
            throw new InvalidHistoryQueryException("employeeId 必须为正数，page 不能小于0，size 必须在1到100之间");
        }
        CurrentEmployee.requireSelf(employeeId);
        if (from != null && to != null && from.isAfter(to)) {
            throw new InvalidHistoryQueryException("from 不能晚于 to");
        }
        Specification<AdjustmentSubmission> filter = (root, query, builder) -> {
            var conditions = new ArrayList<Predicate>();
            // 员工条件始终生效，其他筛选项只有提供时才参与查询。
            conditions.add(builder.equal(root.get("employeeId"), employeeId));
            if (status != null) {
                conditions.add(builder.equal(root.get("status"), status));
            }
            if (from != null) {
                conditions.add(builder.greaterThanOrEqualTo(root.get("submittedAt"), from));
            }
            if (to != null) {
                conditions.add(builder.lessThanOrEqualTo(root.get("submittedAt"), to));
            }
            return builder.and(conditions.toArray(Predicate[]::new));
        };
        var pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "submittedAt", "id"));
        var result = submissionRepository.findAll(filter, pageable).map(this::historyItem);
        return SpringDataPages.from(result);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('" + ApprovalAccess.READ_PENDING + "')")
    public PageResponse<AdjustmentSubmissionHistoryItem> listPending(Long storeId, int page, int size) {
        if ((storeId != null && storeId <= 0) || !Pagination.isValid(page, size)) {
            throw new InvalidHistoryQueryException("storeId 必须为正数，page 不能小于0，size 必须在1到100之间");
        }
        var pageable = PageRequest.of(page, size,
                Sort.by(Sort.Direction.DESC, "submittedAt", "id"));
        var stores = ApprovalAccess.pendingStores(storeId);
        var submissions = submissionRepository.findByStatusAndStoreIdIn(AdjustmentStatus.PENDING, stores, pageable);
        var result = submissions.map(this::historyItem);
        return SpringDataPages.from(result);
    }

    private AdjustmentSubmissionHistoryItem historyItem(AdjustmentSubmission submission) {
        return new AdjustmentSubmissionHistoryItem(
                submission.getId(), submission.getEmployeeId(), submission.getStoreId(),
                submission.getProductId(), submission.getRequestType(), submission.getQuantity(),
                submission.getDescription(), submission.getStatus(), submission.getSubmittedAt(),
                submission.getRejectionDescription());
    }
}
