package com.libo.inventory.approval.controller;

import com.libo.inventory.approval.config.SecurityConfig;
import com.libo.inventory.approval.service.AdjustmentApprovalService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitWebConfig({SecurityConfig.class, ResumeEndpointTest.Beans.class, AdjustmentApprovalController.class})
class ResumeEndpointTest {
    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    static class Beans {
        @Bean AdjustmentApprovalService service() { return mock(AdjustmentApprovalService.class); }
        @Bean JwtDecoder decoder() {
            return token -> Jwt.withTokenValue(token).header("alg", "RS256").subject("2001")
                    .claim("roles", List.of(token.equals("employee") ? "EMPLOYEE" : "MANAGER"))
                    .claim("scope", token.equals("missingScope") ? "openid" : "approval.access").build();
        }
    }

    @Test
    void onlyAuthorizedManagersReachThePlaceholder(@Autowired WebApplicationContext context,
            @Autowired FilterChainProxy security, @Autowired AdjustmentApprovalService service) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        String path = "/api/approvals/operations/resume";
        mvc.perform(post(path)).andExpect(status().isUnauthorized());
        for (var token : List.of("employee", "missingScope")) {
            mvc.perform(post(path).header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        }
        mvc.perform(post(path).header("Authorization", "Bearer manager")).andExpect(status().isNotImplemented());
        verifyNoInteractions(service);
    }
}
