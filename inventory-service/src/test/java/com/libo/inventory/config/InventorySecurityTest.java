package com.libo.inventory.config;

import com.libo.inventory.controller.ProductController;
import com.libo.inventory.dto.StoreProductResponse;
import com.libo.inventory.service.ProductService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitWebConfig({InventorySecurity.class, InventorySecurityTest.Beans.class, ProductController.class})
class InventorySecurityTest {
    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    static class Beans {
        @Bean ProductService products() { return mock(ProductService.class); }
        @Bean JwtDecoder decoder() {
            return token -> {
                var jwt = Jwt.withTokenValue(token).header("alg", "RS256").subject("1001")
                        .expiresAt(Instant.now().plusSeconds(90))
                        .claim("roles", List.of("EMPLOYEE")).claim("storeIds", List.of(1))
                        .claim("scope", List.of(token.equals("wrongScope") ? "submission.access" : "inventory.read"));
                if (!token.equals("direct")) {
                    jwt.claim("client_id", "submission-service").claim("act", Map.of("sub", "submission-service"));
                }
                return jwt.build();
            };
        }
    }

    @Test
    void requiresDelegationAndMatchingStore(@Autowired WebApplicationContext context,
            @Autowired FilterChainProxy security, @Autowired ProductService products) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        var path = "/api/stores/{storeId}/products/101";
        mvc.perform(get(path, 1)).andExpect(status().isUnauthorized());
        for (String token : List.of("direct", "wrongScope")) {
            mvc.perform(get(path, 1).header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        }
        mvc.perform(get(path, 2).header("Authorization", "Bearer delegated")).andExpect(status().isForbidden());
        verifyNoInteractions(products);
        when(products.getProductById(1L, 101L)).thenReturn(Optional.of(new StoreProductResponse()));
        mvc.perform(get(path, 1).header("Authorization", "Bearer delegated")).andExpect(status().isOk());
    }
}
