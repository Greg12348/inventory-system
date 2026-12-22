package com.libo.inventory.submission.controller;

import com.libo.inventory.submission.dto.NotificationResponse;
import com.libo.inventory.common.web.PageResponse;
import com.libo.inventory.submission.dto.UnreadNotificationCountResponse;
import com.libo.inventory.submission.dto.MarkAllNotificationsReadResponse;
import com.libo.inventory.submission.enums.AdjustmentStatus;
import com.libo.inventory.submission.exception.GlobalExceptionHandler;
import com.libo.inventory.submission.exception.NotificationNotFoundException;
import com.libo.inventory.submission.service.NotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 独立 MockMvc，不连接数据库，校验HTTP返回和输入规则。 */
@org.junit.jupiter.api.extension.ExtendWith(com.libo.inventory.submission.security.EmployeeSecurityExtension.class)
class NotificationControllerTest {
    private NotificationService service;
    private MockMvc mockMvc;
    private final UUID id = UUID.fromString("e99ad0a0-cc9c-43b8-94e7-3b0f253fa435");

    @ParameterizedTest
    @ValueSource(longs = {0L, 3L})
    @DisplayName("未读数量接口返回200和unreadCount")
    void unreadCount_returnsCount(long count) throws Exception {
        when(service.unreadCount(1001L)).thenReturn(new UnreadNotificationCountResponse(count));
        mockMvc.perform(get("/api/notifications/unread-count").param("employeeId", "1001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(count));
        verify(service).unreadCount(1001L);
    }



    @BeforeEach
    void setUp() {
        service = mock(NotificationService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new NotificationController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    @DisplayName("通知列表返回200和未读状态")
    void list_returnsNotifications() throws Exception {
        when(service.listByEmployeeId(1001L, false, 0, 20))
                .thenReturn(new PageResponse<>(List.of(response(null)), 0, 20, 1, 1));
        mockMvc.perform(get("/api/notifications").param("employeeId", "1001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].notificationId").value(id.toString()))
                .andExpect(jsonPath("$.content[0].employeeId").value(1001))
                .andExpect(jsonPath("$.content[0].read").value(false))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20));
        verify(service).listByEmployeeId(1001L, false, 0, 20);
    }

    @Test
    @DisplayName("通知列表传递只看未读和分页参数")
    void list_withUnreadFilter_forwardsQuery() throws Exception {
        when(service.listByEmployeeId(1001L, true, 2, 10))
                .thenReturn(new PageResponse<>(List.of(), 2, 10, 0, 0));
        mockMvc.perform(get("/api/notifications").param("employeeId", "1001")
                        .param("unreadOnly", "true").param("page", "2").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(10));
        verify(service).listByEmployeeId(1001L, true, 2, 10);
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=-1", "size=0", "size=101", "page=abc", "unreadOnly=unknown"})
    @DisplayName("非法分页及未读参数返回400")
    void list_withInvalidFilter_returns400(String parameter) throws Exception {
        String[] parts = parameter.split("=", 2);
        mockMvc.perform(get("/api/notifications").param("employeeId", "1001").param(parts[0], parts[1]))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("标记已读返回200和首次阅读时间")
    void markRead_returnsReadNotification() throws Exception {
        when(service.markRead(id, 1001L)).thenReturn(response(Instant.parse("2026-11-11T16:00:00Z")));
        mockMvc.perform(patch("/api/notifications/{id}/read", id).param("employeeId", "1001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.read").value(true))
                .andExpect(jsonPath("$.readAt").value("2026-11-11T16:00:00Z"));
    }

    @Test
    @DisplayName("读取其他员工通知或不存在通知返回404")
    void markRead_whenMissing_returns404() throws Exception {
        com.libo.inventory.submission.security.EmployeeSecurityExtension.login(1002);
        when(service.markRead(id, 1002L)).thenThrow(new NotificationNotFoundException());
        mockMvc.perform(patch("/api/notifications/{id}/read", id).param("employeeId", "1002"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOTIFICATION_NOT_FOUND"));
    }



    @Test
    @DisplayName("通知ID不是UUID时返回400")
    void invalidNotificationId_returns400() throws Exception {
        mockMvc.perform(patch("/api/notifications/invalid/read").param("employeeId", "1001"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        verifyNoInteractions(service);
    }

    private NotificationResponse response(Instant readAt) {
        return new NotificationResponse(id, 1001L, id, AdjustmentStatus.APPROVED,
                "你的申请已批准", "申请已审核通过", Instant.parse("2026-11-11T15:00:00Z"),
                readAt, readAt != null);
    }

    @Test
    @DisplayName("一键已读返回200和本次更新数量")
    void markAllRead_returnsUpdatedCount() throws Exception {
        when(service.markAllRead(1001L)).thenReturn(new MarkAllNotificationsReadResponse(3));
        mockMvc.perform(patch("/api/notifications/read-all").param("employeeId", "1001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(3));
        verify(service).markAllRead(1001L);
    }

    @Test
    @DisplayName("没有未读通知时一键已读仍成功，更新数量为0")
    void markAllRead_whenNoneUnread_returnsZero() throws Exception {
        when(service.markAllRead(1001L)).thenReturn(new MarkAllNotificationsReadResponse(0));
        mockMvc.perform(patch("/api/notifications/read-all").param("employeeId", "1001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(0));
    }


}
