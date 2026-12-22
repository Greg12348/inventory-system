package com.libo.inventory.submission.service;

import com.libo.inventory.submission.dto.NotificationResponse;
import com.libo.inventory.common.web.PageResponse;
import com.libo.inventory.submission.dto.MarkAllNotificationsReadResponse;
import com.libo.inventory.submission.dto.UnreadNotificationCountResponse;
import java.util.UUID;

public interface NotificationService {
    UnreadNotificationCountResponse unreadCount(Long employeeId);
    PageResponse<NotificationResponse> listByEmployeeId(Long employeeId, boolean unreadOnly, int page, int size);
    NotificationResponse markRead(UUID notificationId, Long employeeId);
    MarkAllNotificationsReadResponse markAllRead(Long employeeId);
}
