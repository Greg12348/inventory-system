package com.libo.inventory.submission.service.impl;

import com.libo.inventory.submission.entity.AdjustmentSubmission;
import com.libo.inventory.submission.entity.Notification;
import com.libo.inventory.submission.enums.AdjustmentType;
import com.libo.inventory.submission.exception.NotificationNotFoundException;
import com.libo.inventory.submission.repository.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import com.libo.inventory.submission.exception.InvalidNotificationQueryException;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 模拟仓库，验证通知归属查询、未读状态及首次已读时间。 */
@ExtendWith(MockitoExtension.class)
@org.junit.jupiter.api.extension.ExtendWith(com.libo.inventory.submission.security.EmployeeSecurityExtension.class)
class NotificationServiceImplTest {
    @Mock
    private NotificationRepository repository;
    @InjectMocks
    private NotificationServiceImpl service;

    @ParameterizedTest
    @ValueSource(longs = {0L, 3L, 3000000000L})
    @DisplayName("未读计数返回数据库结果，包含零及超过int范围的数量")
    void unreadCount_returnsRepositoryCount(long count) {
        when(repository.countByEmployeeIdAndReadAtIsNull(1001L)).thenReturn(count);
        assertEquals(count, service.unreadCount(1001L).getUnreadCount());
        verify(repository).countByEmployeeIdAndReadAtIsNull(1001L);
        verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("未读计数拒绝非法员工ID，不查询数据库")
    void unreadCount_whenInvalid_rejectsBeforeQuery() {
        assertThrows(InvalidNotificationQueryException.class, () -> service.unreadCount(null));
        assertThrows(InvalidNotificationQueryException.class, () -> service.unreadCount(0L));
        assertThrows(InvalidNotificationQueryException.class, () -> service.unreadCount(-1L));
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("查询列表保留时间顺序，且不会把通知标成已读")
    void list_preservesOrderAndUnreadState() {
        Notification newest = notification();
        Notification older = notification();
        ReflectionTestUtils.setField(newest, "createdAt", Instant.parse("2026-11-11T16:00:00Z"));
        ReflectionTestUtils.setField(older, "createdAt", Instant.parse("2026-11-10T16:00:00Z"));
        var pageable = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        when(repository.findByEmployeeId(1001L, pageable))
                .thenReturn(new PageImpl<>(List.of(newest, older), pageable, 2));

        var result = service.listByEmployeeId(1001L, false, 0, 20);

        assertEquals(2, result.content().size());
        assertEquals(newest.getId(), result.content().getFirst().getNotificationId());
        assertEquals(older.getId(), result.content().get(1).getNotificationId());
        assertFalse(result.content().getFirst().isRead());
        assertNull(result.content().getFirst().getReadAt());
        assertEquals(2, result.totalElements());
        assertNull(newest.getReadAt());
        verify(repository).findByEmployeeId(1001L, pageable);
    }

    @Test
    @DisplayName("没有通知返回空列表")
    void list_whenEmpty_returnsEmptyList() {
        var pageable = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        when(repository.findByEmployeeId(1001L, pageable)).thenReturn(new PageImpl<>(List.of(), pageable, 0));
        assertTrue(service.listByEmployeeId(1001L, false, 0, 20).content().isEmpty());
    }

    @Test
    @DisplayName("只看未读时按员工及readAt为空分页查询")
    void list_unreadOnly_queriesUnreadRecords() {
        var notification = notification();
        var pageable = PageRequest.of(1, 10, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        when(repository.findByEmployeeIdAndReadAtIsNull(1001L, pageable))
                .thenReturn(new PageImpl<>(List.of(notification), pageable, 11));
        var result = service.listByEmployeeId(1001L, true, 1, 10);
        assertEquals(1, result.page());
        assertEquals(10, result.size());
        assertEquals(11, result.totalElements());
        assertFalse(result.content().getFirst().isRead());
        verify(repository).findByEmployeeIdAndReadAtIsNull(1001L, pageable);
        verify(repository, never()).findByEmployeeId(any(), any());
    }

    @Test
    @DisplayName("直接调用Service时也拒绝非法分页参数")
    void list_whenInvalid_rejectsBeforeQuery() {
        assertThrows(InvalidNotificationQueryException.class, () -> service.listByEmployeeId(1001L, true, -1, 20));
        assertThrows(InvalidNotificationQueryException.class, () -> service.listByEmployeeId(1001L, true, 0, 101));
        assertThrows(InvalidNotificationQueryException.class, () -> service.listByEmployeeId(null, false, 0, 20));
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("标记已读后重复请求，保留首次阅读时间")
    void markRead_isIdempotent() {
        Notification notification = notification();
        UUID id = notification.getId();
        when(repository.findByIdAndEmployeeId(id, 1001L)).thenReturn(Optional.of(notification));
        var first = service.markRead(id, 1001L);
        var second = service.markRead(id, 1001L);
        assertTrue(first.isRead());
        assertNotNull(first.getReadAt());
        assertEquals(first.getReadAt(), second.getReadAt());
        verify(repository, times(2)).findByIdAndEmployeeId(id, 1001L);
    }

    @Test
    @DisplayName("通知不存在或属于其他员工时拒绝读取")
    void markRead_whenNotOwned_throwsNotFound() {
        com.libo.inventory.submission.security.EmployeeSecurityExtension.login(1002);
        UUID id = UUID.randomUUID();
        when(repository.findByIdAndEmployeeId(id, 1002L)).thenReturn(Optional.empty());
        assertThrows(NotificationNotFoundException.class, () -> service.markRead(id, 1002L));
    }

    private Notification notification() {
        var submission = new AdjustmentSubmission(1001L, 1L, 2L, AdjustmentType.DAMAGE,
                3, "包装破损", Instant.now());
        ReflectionTestUtils.setField(submission, "id", UUID.randomUUID());
        submission.approve();
        var notification = new Notification(submission);
        ReflectionTestUtils.setField(notification, "id", UUID.randomUUID());
        return notification;
    }

    @Test
    @DisplayName("一键已读按员工执行批量更新，返回实际更新数量")
    void markAllRead_updatesEmployeeUnreadNotifications() {
        when(repository.markAllUnreadAsRead(eq(1001L), any(Instant.class))).thenReturn(3);
        var result = service.markAllRead(1001L);
        assertEquals(3, result.getUpdatedCount());
        ArgumentCaptor<Instant> timestamp = ArgumentCaptor.forClass(Instant.class);
        verify(repository).markAllUnreadAsRead(eq(1001L), timestamp.capture());
        assertNotNull(timestamp.getValue());
    }

    @Test
    @DisplayName("再次一键已读或没有通知时返回0")
    void markAllRead_whenNothingToUpdate_returnsZero() {
        when(repository.markAllUnreadAsRead(eq(1001L), any(Instant.class))).thenReturn(0);
        assertEquals(0, service.markAllRead(1001L).getUpdatedCount());
    }

    @Test
    @DisplayName("非法员工ID在调用数据库前被拒绝")
    void markAllRead_whenInvalid_rejectsBeforeUpdate() {
        assertThrows(InvalidNotificationQueryException.class, () -> service.markAllRead(null));
        assertThrows(InvalidNotificationQueryException.class, () -> service.markAllRead(0L));
        verifyNoInteractions(repository);
    }
}
