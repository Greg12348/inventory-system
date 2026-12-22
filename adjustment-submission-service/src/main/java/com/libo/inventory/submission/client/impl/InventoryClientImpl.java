package com.libo.inventory.submission.client.impl;

import com.libo.inventory.common.http.HttpCircuitBreakers;
import com.libo.inventory.common.http.HttpRetries;
import com.libo.inventory.common.http.ServiceRestClients;
import com.libo.inventory.common.security.client.TokenExchangeClient;
import com.libo.inventory.submission.security.CurrentEmployee;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import com.libo.inventory.submission.client.InventoryClient;
import com.libo.inventory.submission.dto.InventoryResponse;
import com.libo.inventory.submission.exception.InventoryQueryException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class InventoryClientImpl implements InventoryClient {
    private static final String QUERY = "inventory-query";
    private final HttpRetries retries;
    private final RestClient restClient;
    private final TokenExchangeClient exchange;
    private final HttpCircuitBreakers circuits;

    public InventoryClientImpl(@Value("${inventory-service.base-url}") String baseUrl,
                               @Value("${submission.oauth2.token-uri}") String tokenUri,
                               @Value("${submission.oauth2.client-secret}") String secret,
                               HttpCircuitBreakers circuits, HttpRetries retries) {
        this.retries = retries;
        this.circuits = circuits;
        restClient = ServiceRestClients.create(baseUrl);
        exchange = new TokenExchangeClient(tokenUri, "submission-service", secret, "inventory-service");
    }

    @Override
    public InventoryResponse getProductById(Long storeId, Long productId) {
        return circuits.execute(QUERY, () -> {
            String token = inventoryToken();
            return retries.execute(QUERY, () -> query(storeId, productId, token));
        }, failure -> {
            var error = unavailable();
            error.initCause(failure);
            throw error;
        });
    }

    private InventoryResponse query(Long storeId, Long productId, String token) {
        try {
            InventoryResponse response = restClient.get()
                    .uri("/api/stores/{storeId}/products/{productId}", storeId, productId)
                    .headers(headers -> headers.setBearerAuth(token))
                    .retrieve()
                    .onStatus(status -> status.value() == 403, (request, result) -> {
                        throw new org.springframework.security.access.AccessDeniedException("无权查询该门店库存");
                    })
                    .onStatus(status -> status.value() == 404, (request, result) -> {
                        throw new InventoryQueryException(HttpStatus.NOT_FOUND, "INVENTORY_NOT_FOUND",
                                "该门店没有对应商品的库存记录");
                    })
                    .onStatus(status -> status.value() == 400, (request, result) -> {
                        throw new InventoryQueryException(HttpStatus.BAD_REQUEST, "INVALID_INPUT",
                                "库存查询参数无效");
                    })
                    .body(InventoryResponse.class);
            if (response == null) {
                throw new RestClientException("Empty inventory response");
            }
            return response;
        } catch (RestClientResponseException response) {
            if (response.getStatusCode().is4xxClientError()) {
                // Preserve the existing response for unmapped client errors without tripping the circuit.
                throw unavailable();
            }
            throw response;
        }
    }

    private String inventoryToken() {
        try {
            return exchange.exchange(CurrentEmployee.currentJwt(), "inventory.read").getTokenValue();
        } catch (OAuth2AuthorizationException exception) {
            if (java.util.Set.of("invalid_grant", "invalid_scope").contains(exception.getError().getErrorCode())) {
                throw new org.springframework.security.access.AccessDeniedException("库存查询授权失败");
            }
            throw unavailable();
        } catch (RestClientException exception) {
            // Auth transport errors must not be attributed to Inventory.
            throw unavailable();
        }
    }

    private InventoryQueryException unavailable() {
        return new InventoryQueryException(HttpStatus.SERVICE_UNAVAILABLE,
                "INVENTORY_SERVICE_UNAVAILABLE", "库存服务暂时不可用，请稍后重试");
    }
}
