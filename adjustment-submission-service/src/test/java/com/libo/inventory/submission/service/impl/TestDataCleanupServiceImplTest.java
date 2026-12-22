package com.libo.inventory.submission.service.impl;

import com.libo.inventory.submission.config.TestDataCleanupAccess;
import com.libo.inventory.submission.entity.AdjustmentSubmission;
import com.libo.inventory.submission.exception.SubmissionNotFoundException;
import com.libo.inventory.submission.exception.TestDataCleanupUnavailableException;
import com.libo.inventory.submission.repository.AdjustmentSubmissionRepository;
import com.libo.inventory.submission.repository.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

/** 模拟数据库，核对外键删除顺序与禁止删除的条件。 */
@ExtendWith(MockitoExtension.class)
@ExtendWith(com.libo.inventory.submission.security.EmployeeSecurityExtension.class)
class TestDataCleanupServiceImplTest {
    @Mock
    private TestDataCleanupAccess cleanupAccess;
    @Mock
    private AdjustmentSubmissionRepository submissionRepository;
    @Mock
    private NotificationRepository notificationRepository;
    @InjectMocks
    private TestDataCleanupServiceImpl cleanupService;

    @Test
    @DisplayName("获取申请行锁后先删通知，再删除申请")
    void deleteSubmission_deletesInForeignKeyOrder() {
        UUID id = UUID.randomUUID();
        var submission = mock(AdjustmentSubmission.class);
        when(submission.getEmployeeId()).thenReturn(1001L);
        when(submissionRepository.findSubmissionById(id)).thenReturn(Optional.of(submission));
        cleanupService.deleteSubmission(id);

        var order = inOrder(cleanupAccess, submissionRepository, notificationRepository);
        order.verify(cleanupAccess).requireAvailable();
        order.verify(submissionRepository).findSubmissionById(id);
        order.verify(notificationRepository).deleteBySubmissionId(id);
        order.verify(notificationRepository).flush();
        order.verify(submissionRepository).delete(submission);
    }

    @Test
    @DisplayName("接口失效时直接调用Service也无法删除")
    void deleteSubmission_whenUnavailable_doesNotAccessDatabase() {
        doThrow(new TestDataCleanupUnavailableException()).when(cleanupAccess).requireAvailable();
        assertThrows(TestDataCleanupUnavailableException.class,
                () -> cleanupService.deleteSubmission(UUID.randomUUID()));
        verifyNoInteractions(submissionRepository, notificationRepository);
    }

    @Test
    @DisplayName("申请不存在时不清理通知")
    void deleteSubmission_whenMissing_doesNotDelete() {
        UUID id = UUID.randomUUID();
        when(submissionRepository.findSubmissionById(id)).thenReturn(Optional.empty());
        assertThrows(SubmissionNotFoundException.class, () -> cleanupService.deleteSubmission(id));
        verifyNoInteractions(notificationRepository);
        verify(submissionRepository, never()).delete(any(AdjustmentSubmission.class));
    }

    @Test
    @DisplayName("其他员工的申请返回404且不删除任何数据")
    void deleteSubmission_whenNotOwned_doesNotDelete() {
        UUID id = UUID.randomUUID();
        var submission = mock(AdjustmentSubmission.class);
        when(submission.getEmployeeId()).thenReturn(1002L);
        when(submissionRepository.findSubmissionById(id)).thenReturn(Optional.of(submission));
        assertThrows(SubmissionNotFoundException.class, () -> cleanupService.deleteSubmission(id));
        verifyNoInteractions(notificationRepository);
        verify(submissionRepository, never()).delete(any(AdjustmentSubmission.class));
    }
}
