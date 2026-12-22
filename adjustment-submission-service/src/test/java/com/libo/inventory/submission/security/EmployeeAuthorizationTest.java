package com.libo.inventory.submission.security;

import com.libo.inventory.common.http.HttpRateLimiters;
import com.libo.inventory.submission.client.InventoryClient;
import com.libo.inventory.submission.dto.AdjustmentSubmissionRequest;
import com.libo.inventory.submission.entity.AdjustmentSubmission;
import com.libo.inventory.submission.enums.AdjustmentType;
import com.libo.inventory.submission.exception.SubmissionAlreadyProcessedException;
import com.libo.inventory.submission.exception.SubmissionNotFoundException;
import com.libo.inventory.submission.repository.*;
import com.libo.inventory.submission.service.impl.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.security.access.AccessDeniedException;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 真实Service中的归属和门店校验，无数据库。 */
@ExtendWith(EmployeeSecurityExtension.class)
class EmployeeAuthorizationTest {
    private final AdjustmentSubmissionRepository repository = mock(AdjustmentSubmissionRepository.class);
    private final NotificationRepository notifications = mock(NotificationRepository.class);
    private final AdjustmentSubmissionServiceImpl service = new AdjustmentSubmissionServiceImpl(repository, notifications);

    @Test
    void otherEmployeeCannotReadOrCancelSubmission() {
        UUID id = UUID.randomUUID();
        var other = submission(1002L);
        when(repository.findById(id)).thenReturn(Optional.of(other));
        when(repository.findSubmissionById(id)).thenReturn(Optional.of(other));
        assertThrows(SubmissionNotFoundException.class, () -> service.getById(id));
        assertThrows(SubmissionNotFoundException.class, () -> service.cancel(id, 1001L));
        assertEquals(com.libo.inventory.submission.enums.AdjustmentStatus.PENDING, other.getStatus());
        verifyNoInteractions(notifications);
    }

    @Test
    void ownPendingCanBeCancelledOnce_andCannotBeApprovedAfterwards() {
        UUID id = UUID.randomUUID();
        var own = submission(1001L);
        when(repository.findSubmissionById(id)).thenReturn(Optional.of(own));
        assertEquals(com.libo.inventory.submission.enums.AdjustmentStatus.CANCELLED,
                service.cancel(id, 1001L).getStatus());
        assertThrows(SubmissionAlreadyProcessedException.class, () -> service.cancel(id, 1001L));
        assertThrows(SubmissionAlreadyProcessedException.class, own::approve);
        verifyNoInteractions(notifications);
    }

    @Test
    void foreignStoreRejectedBeforeDatabaseOrHttpCall() {
        var request = new AdjustmentSubmissionRequest();
        request.setStoreId(3L);
        assertThrows(AccessDeniedException.class, () -> service.submit(request));
        var client = mock(InventoryClient.class);
        var limits = mock(HttpRateLimiters.class);
        var inventory = new InventoryQueryServiceImpl(client, limits);
        assertThrows(AccessDeniedException.class, () -> inventory.getProductById(3L, 1L));
        verifyNoInteractions(limits);
        verifyNoInteractions(repository, client);
    }

    @Test
    void directServiceCallCannotSubstituteEmployeeId() {
        assertThrows(AccessDeniedException.class, () -> service.cancel(UUID.randomUUID(), 1002L));
        assertThrows(AccessDeniedException.class,
                () -> service.listByEmployeeId(1002L, null, null, null, 0, 20));
        var notificationService = new NotificationServiceImpl(notifications);
        assertThrows(AccessDeniedException.class, () -> notificationService.unreadCount(1002L));
        assertThrows(AccessDeniedException.class, () -> notificationService.markAllRead(1002L));
        assertThrows(AccessDeniedException.class,
                () -> notificationService.markRead(UUID.randomUUID(), 1002L));
        verifyNoInteractions(repository, notifications);
    }

    private AdjustmentSubmission submission(Long employeeId) {
        return new AdjustmentSubmission(employeeId, 1L, 2L, AdjustmentType.DAMAGE, 1,
                "test", Instant.now());
    }
}
