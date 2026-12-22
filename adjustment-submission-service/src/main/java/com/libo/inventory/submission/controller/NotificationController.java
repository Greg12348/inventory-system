package com.libo.inventory.submission.controller;

import com.libo.inventory.common.web.Pagination;
import com.libo.inventory.submission.security.CurrentEmployee;
import com.libo.inventory.submission.dto.NotificationResponse;
import com.libo.inventory.common.web.PageResponse;
import com.libo.inventory.submission.dto.MarkAllNotificationsReadResponse;
import com.libo.inventory.submission.dto.UnreadNotificationCountResponse;
import com.libo.inventory.submission.service.NotificationService;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationController {
    private final NotificationService notificationService;

    @GetMapping("/unread-count")
    public UnreadNotificationCountResponse unreadCount() {
        return notificationService.unreadCount(CurrentEmployee.id());
    }

    @PatchMapping("/read-all")
    public MarkAllNotificationsReadResponse markAllRead() {
        return notificationService.markAllRead(CurrentEmployee.id());
    }

    @GetMapping
    public PageResponse<NotificationResponse> list(
            @RequestParam(value = "unreadOnly", defaultValue = "false") boolean unreadOnly,
            @RequestParam(value = "page", defaultValue = Pagination.DEFAULT_PAGE)
            @Min(value = Pagination.FIRST_PAGE, message = "page 不能小于 0") int page,
            @RequestParam(value = "size", defaultValue = Pagination.DEFAULT_SIZE)
            @Min(value = Pagination.MIN_SIZE, message = "size 必须大于 0")
            @Max(value = Pagination.MAX_SIZE, message = "size 不能超过 100") int size) {
        return notificationService.listByEmployeeId(CurrentEmployee.id(), unreadOnly, page, size);
    }

    @PatchMapping("/{notificationId}/read")
    public NotificationResponse markRead(
            @PathVariable("notificationId") UUID notificationId) {
        return notificationService.markRead(notificationId, CurrentEmployee.id());
    }
}
