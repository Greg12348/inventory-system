package com.libo.inventory.submission.controller;

import com.libo.inventory.submission.config.TestDataCleanupAccess;
import com.libo.inventory.submission.exception.GlobalExceptionHandler;
import com.libo.inventory.submission.exception.SubmissionNotFoundException;
import com.libo.inventory.submission.service.TestDataCleanupService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 使用独立 MockMvc 验证开关、失效时间和删除响应。 */
class TestDataCleanupControllerTest {
    private static final UUID ID = UUID.fromString("e99ad0a0-cc9c-43b8-94e7-3b0f253fa435");
    private TestDataCleanupService cleanupService;

    @BeforeEach
    void setUp() {
        cleanupService = mock(TestDataCleanupService.class);
    }

    @Test
    @DisplayName("启用且未到期时，删除成功返回204和空响应体")
    void delete_whenAvailable_returnsNoContent() throws Exception {
        mvc(true)
                .perform(delete("/api/test-data/adjustment-requests/{id}", ID))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
        verify(cleanupService).deleteSubmission(ID);
    }

    @Test
    @DisplayName("关闭接口时，即使UUID不合法也先返回404，不执行删除")
    void delete_whenDisabled_returnsNotFound() throws Exception {
        mvc(false)
                .perform(delete("/api/test-data/adjustment-requests/invalid-id"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TEST_DATA_CLEANUP_UNAVAILABLE"));
        verifyNoInteractions(cleanupService);
    }


    @Test
    @DisplayName("有效期内UUID不合法时返回400")
    void delete_whenMalformed_returnsBadRequest() throws Exception {
        mvc(true)
                .perform(delete("/api/test-data/adjustment-requests/invalid-id"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        verifyNoInteractions(cleanupService);
    }

    @Test
    @DisplayName("申请不存在或已删除时返回404")
    void delete_whenMissing_returnsNotFound() throws Exception {
        doThrow(new SubmissionNotFoundException(ID)).when(cleanupService).deleteSubmission(ID);
        mvc(true)
                .perform(delete("/api/test-data/adjustment-requests/{id}", ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SUBMISSION_NOT_FOUND"));
    }

    private MockMvc mvc(boolean enabled) {
        return MockMvcBuilders.standaloneSetup(new TestDataCleanupController(cleanupService))
                .addInterceptors(new TestDataCleanupAccess(enabled))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void availability_whenOpen_returns204_withoutDeleting() throws Exception {
        mvc(true).perform(get("/api/test-data/adjustment-requests"))
                .andExpect(status().isNoContent());
        verifyNoInteractions(cleanupService);
    }

    @Test
    void availability_whenDisabled_returns404() throws Exception {
        mvc(false).perform(get("/api/test-data/adjustment-requests"))
                .andExpect(status().isNotFound());
        verifyNoInteractions(cleanupService);
    }
}
