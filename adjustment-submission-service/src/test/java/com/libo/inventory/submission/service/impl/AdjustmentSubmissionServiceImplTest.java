package com.libo.inventory.submission.service.impl;

import com.libo.inventory.submission.dto.AdjustmentSubmissionRequest;
import com.libo.inventory.submission.dto.AdjustmentSubmissionResponse;
import com.libo.inventory.submission.entity.AdjustmentSubmission;
import com.libo.inventory.submission.entity.Notification;
import com.libo.inventory.submission.repository.NotificationRepository;
import com.libo.inventory.submission.enums.AdjustmentStatus;
import com.libo.inventory.submission.enums.AdjustmentType;
import com.libo.inventory.submission.repository.AdjustmentSubmissionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import com.libo.inventory.submission.exception.SubmissionNotFoundException;
import com.libo.inventory.submission.exception.SubmissionAlreadyProcessedException;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;
import java.util.Set;
import com.libo.inventory.submission.security.ApprovalAccess;
import static com.libo.inventory.submission.security.EmployeeSecurityExtension.loginManager;
import java.util.List;
import java.time.Instant;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.domain.Pageable;
import com.libo.inventory.submission.exception.InvalidHistoryQueryException;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.CriteriaBuilder;

/** 模拟 Repository，验证本地保存和提交响应。 */
@ExtendWith(MockitoExtension.class)
@org.junit.jupiter.api.extension.ExtendWith(com.libo.inventory.submission.security.EmployeeSecurityExtension.class)
class AdjustmentSubmissionServiceImplTest {
    private static final UUID OPERATION = UUID.randomUUID();
    private static final UUID REQUEST_ID = UUID.fromString("e99ad0a0-cc9c-43b8-94e7-3b0f253fa435");

    @Mock
    private AdjustmentSubmissionRepository submissionRepository;
    @Mock
    private NotificationRepository notificationRepository;

    @InjectMocks
    private AdjustmentSubmissionServiceImpl submissionService;

    @Test
    @DisplayName("查看拒绝申请详情时包含员工原说明及拒绝原因")
    void getById_returnsFullDetail() {
        var submission = pendingSubmission();
        submission.reject("缺少证明材料");
        when(submissionRepository.findById(REQUEST_ID)).thenReturn(Optional.of(submission));

        var detail = submissionService.getById(REQUEST_ID);

        assertAll(
                () -> assertEquals(REQUEST_ID, detail.getRequestId()),
                () -> assertEquals(1001L, detail.getEmployeeId()),
                () -> assertEquals(1L, detail.getStoreId()),
                () -> assertEquals(2L, detail.getProductId()),
                () -> assertEquals(AdjustmentType.DAMAGE, detail.getRequestType()),
                () -> assertEquals(3, detail.getQuantity()),
                () -> assertEquals("包装破损", detail.getDescription()),
                () -> assertEquals(AdjustmentStatus.REJECTED, detail.getStatus()),
                () -> assertEquals("缺少证明材料", detail.getRejectionDescription()),
                () -> assertEquals(submission.getSubmittedAt(), detail.getSubmittedAt())
        );
        verify(submissionRepository).findById(REQUEST_ID);
        verifyNoInteractions(notificationRepository);
    }

    @Test
    @DisplayName("详情查询不存在的申请时抛出未找到异常")
    void getById_whenMissing_throwsNotFound() {
        when(submissionRepository.findById(REQUEST_ID)).thenReturn(Optional.empty());
        assertThrows(SubmissionNotFoundException.class, () -> submissionService.getById(REQUEST_ID));
    }

    @Test
    @DisplayName("保存完整申请并返回数据库生成的编号和待审状态")
    void submit_whenSaved_returnsPendingSubmission() {
        // 模拟 JPA 保存时为实体生成申请编号。
        when(submissionRepository.save(any(AdjustmentSubmission.class))).thenAnswer(invocation -> {
            AdjustmentSubmission submission = invocation.getArgument(0);
            ReflectionTestUtils.setField(submission, "id", REQUEST_ID);
            return submission;
        });
        AdjustmentSubmissionResponse result = submissionService.submit(damageRequest());

        // 核对交给数据库的记录，以及从该记录生成的响应。
        ArgumentCaptor<AdjustmentSubmission> captor = ArgumentCaptor.forClass(AdjustmentSubmission.class);
        verify(submissionRepository).save(captor.capture());
        AdjustmentSubmission saved = captor.getValue();
        assertAll(
                () -> assertEquals(1001L, saved.getEmployeeId()),
                () -> assertEquals(2L, saved.getStoreId()),
                () -> assertEquals(7L, saved.getProductId()),
                () -> assertEquals(AdjustmentType.DAMAGE, saved.getRequestType()),
                () -> assertEquals(3, saved.getQuantity()),
                () -> assertEquals("包装破损", saved.getDescription()),
                () -> assertEquals(AdjustmentStatus.PENDING, saved.getStatus()),
                () -> assertEquals(REQUEST_ID, result.getRequestId()),
                () -> assertEquals(AdjustmentStatus.PENDING, result.getStatus()),
                () -> assertNotNull(saved.getSubmittedAt()),
                () -> assertEquals(saved.getSubmittedAt(), result.getSubmittedAt())
        );
    }

    @Test
    @DisplayName("数据库保存失败时不返回提交成功")
    void submit_whenSaveFails_propagatesFailure() {
        var failure = new DataAccessResourceFailureException("数据库暂时不可用");
        when(submissionRepository.save(any(AdjustmentSubmission.class))).thenThrow(failure);

        var actual = assertThrows(DataAccessResourceFailureException.class,
                () -> submissionService.submit(damageRequest()));
        assertSame(failure, actual);
    }

    private AdjustmentSubmissionRequest damageRequest() {
        AdjustmentSubmissionRequest request = new AdjustmentSubmissionRequest();
        request.setStoreId(2L);
        request.setProductId(7L);
        request.setRequestType(AdjustmentType.DAMAGE);
        request.setQuantity(3);
        request.setDescription("包装破损");
        return request;
    }

    @Test
    @DisplayName("批准待审申请，返回APPROVED")
    void approve_whenPending_returnsApproved() {
        loginManager(ApprovalAccess.APPROVE);
        var submission = pendingSubmission();
        when(submissionRepository.findSubmissionById(REQUEST_ID)).thenReturn(Optional.of(submission));

        var result = submissionService.approve(REQUEST_ID, OPERATION, 0L);

        assertEquals(REQUEST_ID, result.getRequestId());
        assertEquals(AdjustmentStatus.APPROVED, result.getStatus());
        assertEquals(AdjustmentStatus.APPROVED, submission.getStatus());
        ArgumentCaptor<Notification> notification = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).save(notification.capture());
        assertAll(
                () -> assertEquals(1001L, notification.getValue().getEmployeeId()),
                () -> assertEquals(REQUEST_ID, notification.getValue().getSubmissionId()),
                () -> assertEquals(AdjustmentStatus.APPROVED, notification.getValue().getType()),
                () -> assertEquals(null, notification.getValue().getReadAt()),
                () -> assertNotNull(notification.getValue().getCreatedAt())
        );
    }

    @Test
    @DisplayName("拒绝待审申请，返回REJECTED")
    void reject_whenPending_returnsRejected() {
        loginManager(ApprovalAccess.REJECT);
        var submission = pendingSubmission();
        when(submissionRepository.findSubmissionById(REQUEST_ID)).thenReturn(Optional.of(submission));

        var result = submissionService.reject(REQUEST_ID, "缺少证明材料", OPERATION, 0L);

        assertEquals(AdjustmentStatus.REJECTED, result.getStatus());
        assertEquals(AdjustmentStatus.REJECTED, submission.getStatus());
        assertEquals("缺少证明材料", submission.getRejectionDescription());
        assertEquals("缺少证明材料", result.getRejectionDescription());
        assertEquals("包装破损", submission.getDescription());
        ArgumentCaptor<Notification> notification = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).save(notification.capture());
        assertAll(
                () -> assertEquals(1001L, notification.getValue().getEmployeeId()),
                () -> assertEquals(REQUEST_ID, notification.getValue().getSubmissionId()),
                () -> assertEquals(AdjustmentStatus.REJECTED, notification.getValue().getType()),
                () -> assertEquals(true, notification.getValue().getMessage().contains("缺少证明材料")),
                () -> assertEquals(null, notification.getValue().getReadAt())
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {"APPROVED", "REJECTED", "CANCELLED"})
    @DisplayName("最终状态不能再批准或拒绝，避免覆盖原审批结果")
    void decide_whenAlreadyProcessed_throwsConflict(String status) {
        var submission = pendingSubmission();
        ReflectionTestUtils.setField(submission, "status", AdjustmentStatus.valueOf(status));
        when(submissionRepository.findSubmissionById(REQUEST_ID)).thenReturn(Optional.of(submission));

        loginManager(ApprovalAccess.APPROVE);
        assertThrows(SubmissionAlreadyProcessedException.class, () -> submissionService.approve(REQUEST_ID, OPERATION, 0L));
        loginManager(ApprovalAccess.REJECT);
        assertThrows(SubmissionAlreadyProcessedException.class, () -> submissionService.reject(REQUEST_ID, "缺少证明材料", OPERATION, 0L));
        assertEquals(AdjustmentStatus.valueOf(status), submission.getStatus());
        verifyNoInteractions(notificationRepository);
    }

    @Test
    @DisplayName("申请不存在时，批准和拒绝均报未找到")
    void decide_whenMissing_throwsNotFound() {
        when(submissionRepository.findSubmissionById(REQUEST_ID)).thenReturn(Optional.empty());
        loginManager(ApprovalAccess.APPROVE);
        assertThrows(SubmissionNotFoundException.class, () -> submissionService.approve(REQUEST_ID, OPERATION, 0L));
        loginManager(ApprovalAccess.REJECT);
        assertThrows(SubmissionNotFoundException.class, () -> submissionService.reject(REQUEST_ID, "缺少证明材料", OPERATION, 0L));
        verifyNoInteractions(notificationRepository);
    }

    @Test
    void neitherDecisionMayChangeAnotherStoreOrSendNotifications() {
        var submission = pendingSubmission();
        ReflectionTestUtils.setField(submission, "storeId", 2L);
        when(submissionRepository.findSubmissionById(REQUEST_ID)).thenReturn(Optional.of(submission));
        loginManager(ApprovalAccess.APPROVE);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> submissionService.approve(REQUEST_ID, OPERATION, 0L));
        loginManager(ApprovalAccess.REJECT);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> submissionService.reject(REQUEST_ID, "invalid", OPERATION, 0L));
        assertEquals(AdjustmentStatus.PENDING, submission.getStatus());
        verifyNoInteractions(notificationRepository);
    }

    private AdjustmentSubmission pendingSubmission() {
        var submission = new AdjustmentSubmission(1001L, 1L, 2L, AdjustmentType.DAMAGE,
                3, "包装破损", Instant.parse("2026-11-10T16:00:00Z"));
        ReflectionTestUtils.setField(submission, "id", REQUEST_ID);
        return submission;
    }

    @Test
    @DisplayName("通知保存失败时抛出异常，由审批事务执行回滚")
    void approve_whenNotificationSaveFails_propagatesFailure() {
        loginManager(ApprovalAccess.APPROVE);
        var submission = pendingSubmission();
        when(submissionRepository.findSubmissionById(REQUEST_ID)).thenReturn(Optional.of(submission));
        var failure = new DataAccessResourceFailureException("通知保存失败");
        when(notificationRepository.save(any(Notification.class))).thenThrow(failure);
        // 此单元测试验证异常传播，数据库回滚由 Spring 事务执行。
        assertSame(failure, assertThrows(DataAccessResourceFailureException.class,
                () -> submissionService.approve(REQUEST_ID, OPERATION, 0L)));
    }

    @Test
    @DisplayName("待处理查询限定PENDING并按时间及ID降序分页")
    void listPending_filtersStatusAndMapsPage() {
        loginManager();
        var pageable = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "submittedAt", "id"));
        var submission = new AdjustmentSubmission(1001L, 1L, 2L, AdjustmentType.DAMAGE,
                3, "包装破损", Instant.parse("2026-11-10T16:00:00Z"));
        ReflectionTestUtils.setField(submission, "id", REQUEST_ID);
        when(submissionRepository.findByStatusAndStoreIdIn(AdjustmentStatus.PENDING, Set.of(1L, 3L), pageable))
                .thenReturn(new PageImpl<>(List.of(submission), pageable, 1));

        var result = submissionService.listPending(null, 0, 20);

        assertAll(
                () -> assertEquals(1, result.content().size()),
                () -> assertEquals(REQUEST_ID, result.content().getFirst().getRequestId()),
                () -> assertEquals(AdjustmentStatus.PENDING, result.content().getFirst().getStatus()),
                () -> assertEquals(1L, result.totalElements()),
                () -> assertEquals(1, result.totalPages()),
                () -> assertEquals(0, result.page()),
                () -> assertEquals(20, result.size())
        );
        verify(submissionRepository).findByStatusAndStoreIdIn(AdjustmentStatus.PENDING, Set.of(1L, 3L), pageable);
    }

    @Test
    @DisplayName("指定门店时按门店和PENDING共同查询")
    void listPending_withStore_filtersStoreAndStatus() {
        loginManager();
        var pageable = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "submittedAt", "id"));
        var submission = pendingSubmission();
        when(submissionRepository.findByStatusAndStoreIdIn(AdjustmentStatus.PENDING, Set.of(1L), pageable))
                .thenReturn(new PageImpl<>(List.of(submission), pageable, 1));
        var result = submissionService.listPending(1L, 0, 20);
        assertEquals(1L, result.content().getFirst().getStoreId());
        assertEquals(AdjustmentStatus.PENDING, result.content().getFirst().getStatus());
        verify(submissionRepository).findByStatusAndStoreIdIn(AdjustmentStatus.PENDING, Set.of(1L), pageable);
    }

    @Test
    @DisplayName("门店没有待审申请时返回空分页")
    void listPending_withNoStoreRecords_returnsEmptyPage() {
        loginManager();
        var pageable = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "submittedAt", "id"));
        when(submissionRepository.findByStatusAndStoreIdIn(AdjustmentStatus.PENDING, Set.of(3L), pageable))
                .thenReturn(new PageImpl<>(List.of(), pageable, 0));
        var result = submissionService.listPending(3L, 0, 20);
        assertEquals(List.of(), result.content());
        assertEquals(0L, result.totalElements());
    }

    @Test
    void pendingDeniesEmployeeAndForeignStoreBeforeQuery() {
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> submissionService.listPending(null, 0, 20));
        loginManager();
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> submissionService.listPending(2L, 0, 20));
        verifyNoInteractions(submissionRepository);
    }

    @Test
    @DisplayName("按员工查询并保留数据库的时间顺序和申请字段")
    void listByEmployeeId_returnsMappedHistory() {
        // Repository 负责按时间排序，Service 保留查询顺序。
        var newest = new AdjustmentSubmission(1001L, 2L, 7L, AdjustmentType.DAMAGE,
                3, "最新申请", Instant.parse("2026-11-10T16:00:00Z"));
        var older = new AdjustmentSubmission(1001L, 1L, 8L, AdjustmentType.MISSING,
                1, "较早申请", Instant.parse("2026-11-09T16:00:00Z"));
        ReflectionTestUtils.setField(newest, "id", REQUEST_ID);
        UUID olderId = UUID.fromString("81a66d95-b56f-49d9-b44a-a05d46cfe271");
        ReflectionTestUtils.setField(older, "id", olderId);
        var pageable = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "submittedAt", "id"));
        when(submissionRepository.findAll(org.mockito.ArgumentMatchers.<Specification<AdjustmentSubmission>>any(), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(newest, older), pageable, 2));

        var result = submissionService.listByEmployeeId(1001L, null, null, null, 0, 20);

        assertEquals(2, result.content().size());
        var first = result.content().getFirst();
        assertAll(
                () -> assertEquals(REQUEST_ID, first.getRequestId()),
                () -> assertEquals(1001L, first.getEmployeeId()),
                () -> assertEquals(2L, first.getStoreId()),
                () -> assertEquals(7L, first.getProductId()),
                () -> assertEquals(AdjustmentType.DAMAGE, first.getRequestType()),
                () -> assertEquals(3, first.getQuantity()),
                () -> assertEquals("最新申请", first.getDescription()),
                () -> assertEquals(AdjustmentStatus.PENDING, first.getStatus()),
                () -> assertEquals(newest.getSubmittedAt(), first.getSubmittedAt()),
                () -> assertEquals(olderId, result.content().get(1).getRequestId())
        );
        verify(submissionRepository).findAll(org.mockito.ArgumentMatchers.<Specification<AdjustmentSubmission>>any(), eq(pageable));
    }

    @Test
    @DisplayName("没有申请时返回空列表")
    void listByEmployeeId_whenNoRecords_returnsEmpty() {
        com.libo.inventory.submission.security.EmployeeSecurityExtension.login(1002);
        when(submissionRepository.findAll(org.mockito.ArgumentMatchers.<Specification<AdjustmentSubmission>>any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        assertEquals(List.of(), submissionService.listByEmployeeId(1002L, null, null, null, 0, 20).content());
    }

    @Test
    @DisplayName("开始时间晚于结束时间时拒绝查询")
    void listByEmployeeId_whenRangeReversed_rejectsBeforeDatabase() {
        assertThrows(InvalidHistoryQueryException.class, () -> submissionService.listByEmployeeId(
                1001L, null, Instant.parse("2026-11-12T00:00:00Z"),
                Instant.parse("2026-11-11T00:00:00Z"), 0, 20));
        verifyNoInteractions(submissionRepository, notificationRepository);
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("历史查询始终限定员工，并组合状态与包含边界的时间范围")
    void listByEmployeeId_buildsCombinedFilter() {
        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");
        when(submissionRepository.findAll(org.mockito.ArgumentMatchers.<Specification<AdjustmentSubmission>>any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        submissionService.listByEmployeeId(1001L, AdjustmentStatus.REJECTED, from, to, 0, 20);

        ArgumentCaptor<Specification<AdjustmentSubmission>> filter = ArgumentCaptor.forClass(Specification.class);
        verify(submissionRepository).findAll(filter.capture(), any(Pageable.class));
        Root<AdjustmentSubmission> root = mock(Root.class);
        Path<Long> employeePath = mock(Path.class);
        Path<AdjustmentStatus> statusPath = mock(Path.class);
        Path<Instant> timePath = mock(Path.class);
        CriteriaBuilder builder = mock(CriteriaBuilder.class);
        when(root.<Long>get("employeeId")).thenReturn(employeePath);
        when(root.<AdjustmentStatus>get("status")).thenReturn(statusPath);
        when(root.<Instant>get("submittedAt")).thenReturn(timePath);
        filter.getValue().toPredicate(root, null, builder);

        verify(builder).equal(employeePath, 1001L);
        verify(builder).equal(statusPath, AdjustmentStatus.REJECTED);
        verify(builder).greaterThanOrEqualTo(timePath, from);
        verify(builder).lessThanOrEqualTo(timePath, to);
    }

    @Test
    void replayReturnsOriginalDecisionWithoutSecondNotification() {
        loginManager(ApprovalAccess.APPROVE);
        var row = pendingSubmission();
        when(submissionRepository.findSubmissionById(REQUEST_ID)).thenReturn(Optional.of(row));
        var first = submissionService.approve(REQUEST_ID, OPERATION, 0L);
        var replay = submissionService.approve(REQUEST_ID, OPERATION, 0L);
        assertEquals(OPERATION, replay.getOperationId());
        assertEquals(first.getDecidedAt(), replay.getDecidedAt());
        verify(notificationRepository).save(any(Notification.class));
    }

    @Test
    void invalidationFencesLateApprovalAndDoesNotIncrementTwice() {
        loginManager(ApprovalAccess.APPROVE);
        var row = pendingSubmission();
        when(submissionRepository.findSubmissionById(REQUEST_ID)).thenReturn(Optional.of(row));
        row.invalidate(0);
        row.invalidate(0);
        assertEquals(1L, row.getApprovalVersion());
        assertThrows(SubmissionAlreadyProcessedException.class,
                () -> submissionService.approve(REQUEST_ID, OPERATION, 0L));
        verifyNoInteractions(notificationRepository);
        assertEquals(AdjustmentStatus.APPROVED,
                submissionService.approve(REQUEST_ID, UUID.randomUUID(), 1L).getStatus());
    }

    @Test
    void snapshot_returnsPendingAdjustmentDetails() {
        loginManager(ApprovalAccess.READ_PENDING);
        var row = pendingSubmission();
        when(submissionRepository.findById(REQUEST_ID)).thenReturn(Optional.of(row));

        var snapshot = submissionService.snapshot(REQUEST_ID, false);
        assertNull(snapshot.getImages());
        var images = org.mockito.Mockito.mock(com.libo.inventory.submission.repository.SubmissionImageRepository.class);
        submissionService.setImageRepository(images);
        var image = new com.libo.inventory.submission.entity.SubmissionImage(
                row, 1, "private/key", "damage.jpg", "image/jpeg", 123);
        when(images.findBySubmission_IdOrderByDisplayOrderAsc(REQUEST_ID)).thenReturn(java.util.List.of(image));
        assertEquals("damage.jpg", submissionService.snapshot(REQUEST_ID, true).getImages().getFirst().fileName());
        assertEquals(row.getEmployeeId(), snapshot.getEmployeeId());
        assertEquals(row.getProductId(), snapshot.getProductId());
        assertEquals(row.getRequestType().name(), snapshot.getRequestType());
        assertEquals(row.getQuantity(), snapshot.getQuantity());
        assertEquals(row.getDescription(), snapshot.getDescription());
    }
}
