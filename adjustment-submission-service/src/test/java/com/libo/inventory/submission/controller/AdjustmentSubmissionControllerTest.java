package com.libo.inventory.submission.controller;

import com.libo.inventory.submission.exception.GlobalExceptionHandler;
import com.libo.inventory.submission.dto.AdjustmentSubmissionResponse;
import com.libo.inventory.submission.dto.AdjustmentSubmissionRequest;
import com.libo.inventory.submission.dto.AdjustmentSubmissionHistoryItem;
import com.libo.inventory.common.web.PageResponse;
import com.libo.inventory.submission.enums.AdjustmentStatus;
import com.libo.inventory.submission.enums.AdjustmentType;
import com.libo.inventory.submission.service.AdjustmentSubmissionService;
import com.libo.inventory.submission.exception.SubmissionNotFoundException;
import com.libo.inventory.submission.exception.SubmissionAlreadyProcessedException;
import com.libo.inventory.submission.exception.InvalidHistoryQueryException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 验证提交 API 的输入校验和保存成功后的响应。 */
@org.junit.jupiter.api.extension.ExtendWith(com.libo.inventory.submission.security.EmployeeSecurityExtension.class)
class AdjustmentSubmissionControllerTest {
    private static final UUID OPERATION = UUID.randomUUID();
    private MockMvc mockMvc;
    private AdjustmentSubmissionService submissionService;

    private static final String VALID_BODY = """
            {"storeId":1,"productId":2,"requestType":"DAMAGE",
             "quantity":3,"description":"包装破损"}
            """;

    @BeforeEach
    void setUp() {
        submissionService = mock(AdjustmentSubmissionService.class);
        AdjustmentSubmissionResponse response = new AdjustmentSubmissionResponse();
        response.setRequestId(UUID.fromString("e99ad0a0-cc9c-43b8-94e7-3b0f253fa435"));
        response.setStatus(AdjustmentStatus.PENDING);
        response.setSubmittedAt(Instant.parse("2026-11-10T16:00:00Z"));
        when(submissionService.submit(any(AdjustmentSubmissionRequest.class))).thenReturn(response);
        mockMvc = MockMvcBuilders.standaloneSetup(new AdjustmentSubmissionController(submissionService))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    @DisplayName("详情接口返回200及完整申请信息")
    void getById_returnsDetail() throws Exception {
        UUID id = UUID.fromString("e99ad0a0-cc9c-43b8-94e7-3b0f253fa435");
        var detail = new AdjustmentSubmissionHistoryItem(id, 1001L, 1L, 2L, AdjustmentType.DAMAGE,
                3, "包装破损", AdjustmentStatus.REJECTED,
                Instant.parse("2026-11-10T16:00:00Z"), "缺少证明材料");
        when(submissionService.getById(id)).thenReturn(detail);
        mockMvc.perform(get("/api/adjustment-requests/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requestId").value(id.toString()))
                .andExpect(jsonPath("$.employeeId").value(1001))
                .andExpect(jsonPath("$.storeId").value(1))
                .andExpect(jsonPath("$.productId").value(2))
                .andExpect(jsonPath("$.requestType").value("DAMAGE"))
                .andExpect(jsonPath("$.quantity").value(3))
                .andExpect(jsonPath("$.description").value("包装破损"))
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.submittedAt").value("2026-11-10T16:00:00Z"))
                .andExpect(jsonPath("$.rejectionDescription").value("缺少证明材料"));
        verify(submissionService).getById(id);
    }

    @Test
    @DisplayName("详情查询不存在的UUID时返回404")
    void getById_whenMissing_returns404() throws Exception {
        UUID id = UUID.fromString("e99ad0a0-cc9c-43b8-94e7-3b0f253fa435");
        when(submissionService.getById(id)).thenThrow(new SubmissionNotFoundException(id));
        mockMvc.perform(get("/api/adjustment-requests/{id}", id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SUBMISSION_NOT_FOUND"));
    }

    @Test
    @DisplayName("详情查询非法UUID时返回400，不调用Service")
    void getById_whenMalformed_returns400() throws Exception {
        mockMvc.perform(get("/api/adjustment-requests/not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        verifyNoInteractions(submissionService);
    }

    @Test
    @DisplayName("批准接口返回200和APPROVED")
    void approve_returnsApproved() throws Exception {
        UUID id = UUID.fromString("e99ad0a0-cc9c-43b8-94e7-3b0f253fa435");
        AdjustmentSubmissionResponse response = new AdjustmentSubmissionResponse();
        response.setRequestId(id);
        response.setStatus(AdjustmentStatus.APPROVED);
        response.setSubmittedAt(Instant.parse("2026-11-10T16:00:00Z"));
        when(submissionService.approve(id, OPERATION, 0L)).thenReturn(response);
        mockMvc.perform(post("/api/adjustment-requests/{id}/approve", id)
                        .header("Idempotency-Key", OPERATION.toString()).header("Approval-Version", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requestId").value(id.toString()))
                .andExpect(jsonPath("$.status").value("APPROVED"));
        verify(submissionService).approve(id, OPERATION, 0L);
    }

    @Test
    @DisplayName("拒绝接口返回200和REJECTED")
    void reject_returnsRejected() throws Exception {
        UUID id = UUID.fromString("e99ad0a0-cc9c-43b8-94e7-3b0f253fa435");
        AdjustmentSubmissionResponse response = new AdjustmentSubmissionResponse();
        response.setRequestId(id);
        response.setStatus(AdjustmentStatus.REJECTED);
        response.setRejectionDescription("缺少证明材料");
        when(submissionService.reject(id, "缺少证明材料", OPERATION, 0L)).thenReturn(response);
        mockMvc.perform(post("/api/adjustment-requests/{id}/reject", id)
                        .header("Idempotency-Key", OPERATION.toString()).header("Approval-Version", "0")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"description\":\"缺少证明材料\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.rejectionDescription").value("缺少证明材料"));
        verify(submissionService).reject(id, "缺少证明材料", OPERATION, 0L);
    }

    @Test
    @DisplayName("不存在的申请返回404")
    void approve_whenMissing_returnsNotFound() throws Exception {
        UUID id = UUID.fromString("e99ad0a0-cc9c-43b8-94e7-3b0f253fa435");
        when(submissionService.approve(id, OPERATION, 0L)).thenThrow(new SubmissionNotFoundException(id));
        mockMvc.perform(post("/api/adjustment-requests/{id}/approve", id)
                        .header("Idempotency-Key", OPERATION.toString()).header("Approval-Version", "0"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SUBMISSION_NOT_FOUND"));
    }

    @Test
    @DisplayName("重复处理返回409")
    void reject_whenProcessed_returnsConflict() throws Exception {
        UUID id = UUID.fromString("e99ad0a0-cc9c-43b8-94e7-3b0f253fa435");
        when(submissionService.reject(id, "缺少证明材料", OPERATION, 0L))
                .thenThrow(new SubmissionAlreadyProcessedException(AdjustmentStatus.APPROVED));
        mockMvc.perform(post("/api/adjustment-requests/{id}/reject", id)
                        .header("Idempotency-Key", OPERATION.toString()).header("Approval-Version", "0")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"description\":\"缺少证明材料\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUBMISSION_ALREADY_PROCESSED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "{\"description\":null}", "{\"description\":\"\"}", "{\"description\":\"   \"}"})
    @DisplayName("拒绝请求缺少原因、Body缺失或原因空白时返回400")
    void reject_whenDescriptionMissing_returnsBadRequest(String body) throws Exception {
        mockMvc.perform(post("/api/adjustment-requests/e99ad0a0-cc9c-43b8-94e7-3b0f253fa435/reject")
                        .header("Idempotency-Key", OPERATION.toString()).header("Approval-Version", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        verifyNoInteractions(submissionService);
    }

    @Test
    @DisplayName("拒绝原因超过500字符时返回400")
    void reject_whenDescriptionTooLong_returnsBadRequest() throws Exception {
        mockMvc.perform(post("/api/adjustment-requests/e99ad0a0-cc9c-43b8-94e7-3b0f253fa435/reject")
                        .header("Idempotency-Key", OPERATION.toString()).header("Approval-Version", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"" + "a".repeat(501) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("description"));
        verifyNoInteractions(submissionService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"approve", "reject"})
    @DisplayName("申请编号不是UUID时返回400")
    void decide_whenInvalidId_returnsBadRequest(String action) throws Exception {
        mockMvc.perform(post("/api/adjustment-requests/invalid-id/" + action))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        verifyNoInteractions(submissionService);
    }

    @Test
    @DisplayName("待处理列表默认查询第一页，每页20条")
    void listPending_withDefaults_returnsPage() throws Exception {
        when(submissionService.listPending(null, 0, 20))
                .thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0));
        mockMvc.perform(get("/api/adjustment-requests/pending"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(0));
        verify(submissionService).listPending(null, 0, 20);
    }

    @Test
    @DisplayName("待处理列表使用调用方指定的页码和大小")
    void listPending_withExplicitPage_forwardsParameters() throws Exception {
        when(submissionService.listPending(null, 1, 10))
                .thenReturn(new PageResponse<>(List.of(), 1, 10, 10, 1));
        mockMvc.perform(get("/api/adjustment-requests/pending").param("page", "1").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(10));
        verify(submissionService).listPending(null, 1, 10);
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=-1", "size=0", "size=101", "page=abc", "size=abc",
            "storeId=0", "storeId=-1", "storeId=abc", "storeId=9223372036854775808"})
    @DisplayName("分页参数不合法时返回400，不执行查询")
    void listPending_whenInvalid_rejectsQuery(String parameter) throws Exception {
        String[] parts = parameter.split("=");
        mockMvc.perform(get("/api/adjustment-requests/pending").param(parts[0], parts[1]))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        verifyNoInteractions(submissionService);
    }

    @Test
    @DisplayName("待审列表传递门店筛选及分页参数")
    void listPending_withStore_forwardsFilter() throws Exception {
        when(submissionService.listPending(2L, 1, 10))
                .thenReturn(new PageResponse<>(List.of(), 1, 10, 0, 0));
        mockMvc.perform(get("/api/adjustment-requests/pending")
                        .param("storeId", "2").param("page", "1").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.content").isEmpty());
        verify(submissionService).listPending(2L, 1, 10);
    }

    @Test
    @DisplayName("员工历史默认返回第一页和完整申请字段")
    void list_whenEmployeeHasSubmission_returnsHistory() throws Exception {
        var item = new AdjustmentSubmissionHistoryItem(
                UUID.fromString("e99ad0a0-cc9c-43b8-94e7-3b0f253fa435"),
                1001L, 1L, 2L, AdjustmentType.DAMAGE, 3, "包装破损",
                AdjustmentStatus.PENDING, Instant.parse("2026-11-10T16:00:00Z"), null);
        when(submissionService.listByEmployeeId(1001L, null, null, null, 0, 20))
                .thenReturn(new PageResponse<>(List.of(item), 0, 20, 1, 1));

        mockMvc.perform(get("/api/adjustment-requests").param("employeeId", "1001"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].requestId").value(item.getRequestId().toString()))
                .andExpect(jsonPath("$.content[0].employeeId").value(1001))
                .andExpect(jsonPath("$.content[0].storeId").value(1))
                .andExpect(jsonPath("$.content[0].productId").value(2))
                .andExpect(jsonPath("$.content[0].requestType").value("DAMAGE"))
                .andExpect(jsonPath("$.content[0].quantity").value(3))
                .andExpect(jsonPath("$.content[0].description").value("包装破损"))
                .andExpect(jsonPath("$.content[0].status").value("PENDING"))
                .andExpect(jsonPath("$.content[0].submittedAt").value("2026-11-10T16:00:00Z"))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(1));
        verify(submissionService).listByEmployeeId(1001L, null, null, null, 0, 20);
    }

    @Test
    @DisplayName("员工没有申请时返回空的分页内容")
    void list_whenEmployeeHasNoSubmission_returnsEmptyArray() throws Exception {
        com.libo.inventory.submission.security.EmployeeSecurityExtension.login(1002);
        when(submissionService.listByEmployeeId(1002L, null, null, null, 0, 20))
                .thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0));

        mockMvc.perform(get("/api/adjustment-requests").param("employeeId", "1002"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.totalPages").value(0));
        verify(submissionService).listByEmployeeId(1002L, null, null, null, 0, 20);
    }

    @ParameterizedTest
    @ValueSource(strings = {"status=UNKNOWN", "from=not-a-date", "to=not-a-date", "page=-1", "size=0", "size=101"})
    @DisplayName("历史查询拒绝非法状态、时间与分页参数")
    void list_whenFilterInvalid_returns400(String parameter) throws Exception {
        String[] parts = parameter.split("=", 2);
        mockMvc.perform(get("/api/adjustment-requests").param("employeeId", "1001").param(parts[0], parts[1]))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        verifyNoInteractions(submissionService);
    }

    @Test
    @DisplayName("状态和UTC时间范围连同分页参数传给Service")
    void list_withFilters_forwardsTypedParameters() throws Exception {
        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-01T00:00:00Z");
        when(submissionService.listByEmployeeId(1001L, AdjustmentStatus.APPROVED, from, to, 1, 10))
                .thenReturn(new PageResponse<>(List.of(), 1, 10, 0, 0));
        mockMvc.perform(get("/api/adjustment-requests").param("employeeId", "1001")
                        .param("status", "APPROVED").param("from", from.toString()).param("to", to.toString())
                        .param("page", "1").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(10));
        verify(submissionService).listByEmployeeId(1001L, AdjustmentStatus.APPROVED, from, to, 1, 10);
    }

    @Test
    @DisplayName("历史查询时间倒置返回统一400")
    void list_whenRangeReversed_returns400() throws Exception {
        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        Instant to = Instant.parse("2026-11-01T00:00:00Z");
        when(submissionService.listByEmployeeId(1001L, null, from, to, 0, 20))
                .thenThrow(new InvalidHistoryQueryException("from 不能晚于 to"));
        mockMvc.perform(get("/api/adjustment-requests").param("employeeId", "1001")
                        .param("from", from.toString()).param("to", to.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }



    @ParameterizedTest
    @ValueSource(strings = {"MISSING", "DAMAGE", "EXPIRED", "SPOILAGE", "THEFT", "OTHER"})
    @DisplayName("六种合法申请类型返回201和待审申请信息")
    void submit_whenValid_returnsCreated(String type) throws Exception {
        mockMvc.perform(post("/api/adjustment-requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY.replace("DAMAGE", type)))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.requestId").value("e99ad0a0-cc9c-43b8-94e7-3b0f253fa435"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.submittedAt").value("2026-11-10T16:00:00Z"));

        // 核对 JSON 反序列化后传给 Service 的字段，确认 POST 路由正确执行。
        ArgumentCaptor<AdjustmentSubmissionRequest> captor =
                ArgumentCaptor.forClass(AdjustmentSubmissionRequest.class);
        verify(submissionService).submit(captor.capture());
        AdjustmentSubmissionRequest submitted = captor.getValue();
        assertAll(
                () -> assertEquals(1L, submitted.getStoreId()),
                () -> assertEquals(2L, submitted.getProductId()),
                () -> assertEquals(AdjustmentType.valueOf(type), submitted.getRequestType()),
                () -> assertEquals(3, submitted.getQuantity()),
                () -> assertEquals("包装破损", submitted.getDescription())
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {"storeId", "productId", "quantity"})
    @DisplayName("所有数字字段拒绝零，返回具体字段错误")
    void submit_whenZero_returnsFieldError(String field) throws Exception {
        String body = VALID_BODY.replaceAll("\"" + field + "\":\\d+", "\"" + field + "\":0");
        mockMvc.perform(post("/api/adjustment-requests")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.errors[0].field").value(field));
    }






    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"storeId\":1,\"productId\":2,\"quantity\":3,\"description\":\"说明\"}",
            "{\"storeId\":1,\"productId\":2,\"requestType\":\"DAMAGE\",\"quantity\":3,\"description\":\"  \"}",
            "{\"storeId\":-1,\"productId\":2,\"requestType\":\"DAMAGE\",\"quantity\":3,\"description\":\"说明\"}"
    })
    @DisplayName("缺失必填字段、空白说明或负数返回统一400")
    void submit_whenConstraintsFail_returnsBadRequest(String body) throws Exception {
        mockMvc.perform(post("/api/adjustment-requests")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.errors").isNotEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "[]", "null", "{\"requestType\":\"RESTOCK\"}", "{\"storeId\":\"abc\"}"})
    @DisplayName("空Body、错误JSON、错误类型和未知枚举返回统一400")
    void submit_whenBodyUnreadable_returnsBadRequest(String body) throws Exception {
        mockMvc.perform(post("/api/adjustment-requests")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.instance").value("/api/adjustment-requests"));
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 501})
    @DisplayName("说明最多500字符：边界允许，超过边界拒绝")
    void submit_descriptionLengthBoundary(int length) throws Exception {
        mockMvc.perform(post("/api/adjustment-requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY.replace("包装破损", "a".repeat(length))))
                .andExpect(status().is(length == 500 ? 201 : 400));
    }
}
