package com.libo.inventory.submission.security;

import com.libo.inventory.submission.config.SecurityConfig;
import com.libo.inventory.submission.controller.*;
import com.libo.inventory.submission.dto.UnreadNotificationCountResponse;
import com.libo.inventory.submission.mongo.document.AdjustmentTemplate;
import com.libo.inventory.submission.mongo.document.TemplateFieldType;
import java.util.Optional;
import com.libo.inventory.submission.exception.GlobalExceptionHandler;
import com.libo.inventory.submission.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 真实SecurityFilterChain，不启动数据库；Decoder模拟身份，验签另有独立测试。 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = {SecurityConfig.class,
        com.libo.inventory.submission.config.TestDataCleanupWebConfig.class,
        EmployeeHttpSecurityTest.Beans.class})
class EmployeeHttpSecurityTest {
    private static final UUID OPERATION = UUID.randomUUID();
    @Autowired WebApplicationContext context;
    @Autowired JwtDecoder decoder;
    @Autowired NotificationService notifications;
    @Autowired AdjustmentSubmissionService submissions;
    @Autowired AdjustmentTemplateService templates;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reset(decoder, notifications, submissions, templates);
        when(decoder.decode("employee")).thenReturn(token("EMPLOYEE"));
        when(decoder.decode("manager")).thenReturn(token("MANAGER"));
        when(decoder.decode("invalid")).thenThrow(new BadJwtException("invalid signature"));
        when(notifications.unreadCount(1001L)).thenReturn(new UnreadNotificationCountResponse(4));
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void employeeGetsBothTemplateVersionsAndSeparateFields() throws Exception {
        String path = "/api/adjustment-templates/DAMAGE";
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).header("Authorization", "Bearer manager")).andExpect(status().isForbidden());
        verifyNoInteractions(templates);
        var quantity = new AdjustmentTemplate.FieldDefinition("quantity", "Quantity", TemplateFieldType.NUMBER,
                true, null, null, true, 1L, null);
        var severity = new AdjustmentTemplate.FieldDefinition("severity", "Severity", TemplateFieldType.ENUM,
                true, List.of("LOW", "HIGH"), null, null, null, null);
        when(templates.getCommonTemplate()).thenReturn(Optional.of(
                new AdjustmentTemplate("COMMON_V1", "COMMON", "Common", 1, true, List.of(quantity))));
        when(templates.getActiveTemplate("DAMAGE")).thenReturn(Optional.of(
                new AdjustmentTemplate("DAMAGE_V2", "DAMAGE", "Damage", 2, true, List.of(severity))));
        mvc.perform(get(path).header("Authorization", "Bearer employee"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requestType").value("DAMAGE"))
                .andExpect(jsonPath("$.commonTemplateVersion").value(1))
                .andExpect(jsonPath("$.templateVersion").value(2))
                .andExpect(jsonPath("$.commonFields[0].name").value("quantity"))
                .andExpect(jsonPath("$.commonFields[0].min").value(1))
                .andExpect(jsonPath("$.specificFields[0].name").value("severity"))
                .andExpect(jsonPath("$.specificFields[0].options[1]").value("HIGH"));
        when(templates.getCommonTemplate()).thenReturn(Optional.of(
                new AdjustmentTemplate("COMMON_V1", "COMMON", "Common", 1, true, List.of(severity))));
        mvc.perform(get(path).header("Authorization", "Bearer employee"))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void missingTemplatesDoNotReturnPartialForms() throws Exception {
        String path = "/api/adjustment-templates/DAMAGE";
        mvc.perform(get(path).header("Authorization", "Bearer employee")).andExpect(status().isNotFound());
        verify(templates, never()).getCommonTemplate();
        when(templates.getActiveTemplate("DAMAGE")).thenReturn(Optional.of(
                new AdjustmentTemplate("DAMAGE_V1", "DAMAGE", "Damage", 1, true, List.of())));
        mvc.perform(get(path).header("Authorization", "Bearer employee"))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void onlyEmployeesCanListAvailableTypes() throws Exception {
        String path = "/api/adjustment-templates";
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).header("Authorization", "Bearer manager")).andExpect(status().isForbidden());
        verifyNoInteractions(templates);

        when(templates.getAvailableTypes()).thenReturn(List.of(
                new AdjustmentTemplateService.AvailableType("DAMAGE", "Damage")));
        mvc.perform(get(path).header("Authorization", "Bearer employee"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].requestType").value("DAMAGE"))
                .andExpect(jsonPath("$[0].displayName").value("Damage"))
                .andExpect(jsonPath("$[0].fields").doesNotExist());
        verify(templates).getAvailableTypes();
    }

    @Test
    void missingOrInvalidToken_returns401() throws Exception {
        mvc.perform(get("/api/notifications/unread-count")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/notifications/unread-count").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        verifyNoInteractions(notifications);
    }

    @Test
    void employeeIdComesFromToken_notQueryParameter() throws Exception {
        mvc.perform(get("/api/notifications/unread-count").param("employeeId", "9999")
                        .header("Authorization", "Bearer employee"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.unreadCount").value(4));
        verify(notifications).unreadCount(1001L);
        verify(notifications, never()).unreadCount(9999L);
    }

    @Test
    void managerCannotUseEmployeeApi() throws Exception {
        mvc.perform(get("/api/notifications/unread-count").header("Authorization", "Bearer manager"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(notifications);
    }

    @Test
    void pendingRequiresDelegatedManagerAndReadScope() throws Exception {
        var path = "/api/adjustment-requests/pending";
        var delegated = EmployeeSecurityExtension.managerToken();
        when(decoder.decode("delegated")).thenReturn(delegated);
        mvc.perform(get(path).header("Authorization", "Bearer delegated")).andExpect(status().isOk());
        verify(submissions).listPending(null, 0, 20);
        for (String claim : List.of("act", "client_id", "scope", "roles")) {
            when(decoder.decode("missing")).thenReturn(Jwt.withTokenValue("missing").header("alg","RS256")
                    .claims(values -> { values.putAll(delegated.getClaims()); values.remove(claim); }).build());
            mvc.perform(get(path).header("Authorization", "Bearer missing")).andExpect(status().isForbidden());
        }
        for (String action : List.of("approve", "reject")) {
            mvc.perform(post("/api/adjustment-requests/" + UUID.randomUUID() + "/" + action)
                    .header("Authorization", "Bearer delegated")).andExpect(status().isForbidden());
        }
    }

    @Test
    void approvalAndRejectionTokensAreNotInterchangeable() throws Exception {
        var id = UUID.randomUUID();
        var base = "/api/adjustment-requests/" + id;
        when(decoder.decode("approve")).thenReturn(EmployeeSecurityExtension.managerToken(ApprovalAccess.APPROVE));
        when(decoder.decode("reject")).thenReturn(EmployeeSecurityExtension.managerToken(ApprovalAccess.REJECT));
        mvc.perform(post(base + "/approve")
                        .header("Idempotency-Key", OPERATION.toString()).header("Approval-Version", "0").header("Authorization", "Bearer reject"))
                .andExpect(status().isForbidden());
        mvc.perform(post(base + "/reject")
                        .header("Idempotency-Key", OPERATION.toString()).header("Approval-Version", "0").header("Authorization", "Bearer approve"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(submissions);
        mvc.perform(post(base + "/approve")
                        .header("Idempotency-Key", OPERATION.toString()).header("Approval-Version", "0").header("Authorization", "Bearer approve"))
                .andExpect(status().isOk());
        mvc.perform(post(base + "/reject")
                        .header("Idempotency-Key", OPERATION.toString()).header("Approval-Version", "0").header("Authorization", "Bearer reject")
                        .contentType("application/json").content("{\"description\":\"reason\"}"))
                .andExpect(status().isOk());
        verify(submissions).approve(id, OPERATION, 0L);
        verify(submissions).reject(id, "reason", OPERATION, 0L);
    }

    @Test
    void privilegedAndUnknownRoutesAreDenied() throws Exception {
        String id = UUID.randomUUID().toString();
        for (String action : List.of("approve", "reject")) {
            mvc.perform(post("/api/adjustment-requests/" + id + "/" + action)
                            .header("Authorization", "Bearer employee"))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/adjustment-requests/pending").header("Authorization", "Bearer employee"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/test-data/adjustment-requests/" + id)
                        .header("Authorization", "Bearer employee"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TEST_DATA_CLEANUP_UNAVAILABLE"));
        mvc.perform(get("/unknown").header("Authorization", "Bearer employee"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(submissions);
    }

    @Test
    void cleanupRequiresEmployeeAndChecksAvailability() throws Exception {
        mvc.perform(get("/api/test-data/adjustment-requests"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/test-data/adjustment-requests").header("Authorization", "Bearer manager"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/test-data/adjustment-requests").header("Authorization", "Bearer employee"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TEST_DATA_CLEANUP_UNAVAILABLE"));
    }

    @Test
    void cancelUsesTokenIdentityWithoutEmployeeParameter() throws Exception {
        UUID id = UUID.randomUUID();
        mvc.perform(post("/api/adjustment-requests/{id}/cancel", id)
                        .header("Authorization", "Bearer employee"))
                .andExpect(status().isOk());
        verify(submissions).cancel(id, 1001L);
    }

    private Jwt token(String role) {
        var now = Instant.now();
        return Jwt.withTokenValue("test").header("alg", "RS256").subject("1001")
                .issuedAt(now).expiresAt(now.plusSeconds(900))
                .claim("roles", List.of(role)).claim("storeIds", List.of(1)).build();
    }

    // Registered explicitly by @ContextConfiguration, outside application component scanning.
    @EnableWebMvc
    static class Beans {
        @Bean JwtDecoder jwtDecoder() { return mock(JwtDecoder.class); }
        @Bean NotificationService notifications() { return mock(NotificationService.class); }
        @Bean AdjustmentSubmissionService submissions() { return mock(AdjustmentSubmissionService.class); }
        @Bean AdjustmentTemplateService templates() { return mock(AdjustmentTemplateService.class); }
        @Bean AdjustmentTemplateController templateController(AdjustmentTemplateService service) {
            return new AdjustmentTemplateController(service);
        }
        @Bean NotificationController notificationController(NotificationService service) {
            return new NotificationController(service);
        }
        @Bean AdjustmentSubmissionController submissionController(AdjustmentSubmissionService service) {
            return new AdjustmentSubmissionController(service);
        }
        @Bean GlobalExceptionHandler advice() { return new GlobalExceptionHandler(); }
        @Bean com.libo.inventory.submission.config.TestDataCleanupAccess cleanupAccess() {
            return new com.libo.inventory.submission.config.TestDataCleanupAccess(false);
        }
        @Bean TestDataCleanupService cleanupService() { return mock(TestDataCleanupService.class); }
        @Bean TestDataCleanupController cleanupController(TestDataCleanupService service) {
            return new TestDataCleanupController(service);
        }
    }
}
