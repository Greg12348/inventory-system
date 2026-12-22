package com.libo.inventory.submission.service.impl;

import com.libo.inventory.submission.config.TestDataCleanupAccess;
import com.libo.inventory.submission.exception.SubmissionNotFoundException;
import com.libo.inventory.submission.repository.AdjustmentSubmissionRepository;
import com.libo.inventory.submission.repository.NotificationRepository;
import com.libo.inventory.submission.service.TestDataCleanupService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.libo.inventory.submission.security.CurrentEmployee;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class TestDataCleanupServiceImpl implements TestDataCleanupService {
    private final TestDataCleanupAccess cleanupAccess;
    private final AdjustmentSubmissionRepository submissionRepository;
    private final NotificationRepository notificationRepository;

    @Override
    @Transactional
    public void deleteSubmission(UUID requestId) {
        cleanupAccess.requireAvailable();
        Long employeeId = CurrentEmployee.id();
        // 与 approve/reject 使用同一行锁，避免清理与审批交叉执行。
        var submission = submissionRepository.findSubmissionById(requestId)
                .orElseThrow(() -> new SubmissionNotFoundException(requestId));
        if (!employeeId.equals(submission.getEmployeeId())) {
            throw new SubmissionNotFoundException(requestId);
        }
        notificationRepository.deleteBySubmissionId(requestId);
        // 在删除父申请前执行通知删除，满足外键约束。
        notificationRepository.flush();
        submissionRepository.delete(submission);
    }
}
