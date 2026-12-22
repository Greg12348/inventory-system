package com.libo.inventory.submission.service.impl;

import com.libo.inventory.common.web.SpringDataPages;
import com.libo.inventory.common.web.Pagination;
import com.libo.inventory.submission.security.CurrentEmployee;
import com.libo.inventory.submission.dto.NotificationResponse;
import com.libo.inventory.common.web.PageResponse;
import com.libo.inventory.submission.dto.MarkAllNotificationsReadResponse;
import com.libo.inventory.submission.dto.UnreadNotificationCountResponse;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import com.libo.inventory.submission.exception.InvalidNotificationQueryException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import com.libo.inventory.submission.entity.Notification;
import com.libo.inventory.submission.exception.NotificationNotFoundException;
import com.libo.inventory.submission.repository.NotificationRepository;
import com.libo.inventory.submission.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class NotificationServiceImpl implements NotificationService {
    private final NotificationRepository notificationRepository;

    @Override
    @Transactional(readOnly = true)
    public UnreadNotificationCountResponse unreadCount(Long employeeId) {
        if (employeeId == null || employeeId <= 0) {
            throw new InvalidNotificationQueryException();
        }
        // 数据库直接执行COUNT，只统计该员工的未读记录。
        CurrentEmployee.requireSelf(employeeId);
        return new UnreadNotificationCountResponse(
                notificationRepository.countByEmployeeIdAndReadAtIsNull(employeeId));
    }

    @Override
    @Transactional
    public MarkAllNotificationsReadResponse markAllRead(Long employeeId) {
        if (employeeId == null || employeeId <= 0) {
            throw new InvalidNotificationQueryException();
        }
        CurrentEmployee.requireSelf(employeeId);
        Instant readAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        int updated = notificationRepository.markAllUnreadAsRead(employeeId, readAt);
        return new MarkAllNotificationsReadResponse(updated);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<NotificationResponse> listByEmployeeId(Long employeeId, boolean unreadOnly, int page, int size) {
        if (employeeId == null || employeeId <= 0 || !Pagination.isValid(page, size)) {
            throw new InvalidNotificationQueryException();
        }
        // 轮询列表只读取数据，打开列表不会将通知标记为已读。
        CurrentEmployee.requireSelf(employeeId);
        var pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        var notifications = unreadOnly
                ? notificationRepository.findByEmployeeIdAndReadAtIsNull(employeeId, pageable)
                : notificationRepository.findByEmployeeId(employeeId, pageable);
        var result = notifications.map(this::response);
        return SpringDataPages.from(result);
    }

    @Override
    @Transactional
    public NotificationResponse markRead(UUID notificationId, Long employeeId) {
        CurrentEmployee.requireSelf(employeeId);
        Notification notification = notificationRepository.findByIdAndEmployeeId(notificationId, employeeId)
                .orElseThrow(NotificationNotFoundException::new);
        // 行锁与实体方法一起保证重复请求保留首次已读时间。
        notification.markRead();
        return response(notification);
    }

    private NotificationResponse response(Notification notification) {
        return new NotificationResponse(
                notification.getId(), notification.getEmployeeId(), notification.getSubmissionId(),
                notification.getType(), notification.getTitle(), notification.getMessage(),
                notification.getCreatedAt(), notification.getReadAt(), notification.getReadAt() != null);
    }
}
