package com.libo.inventory.approval.client;

import com.libo.inventory.common.web.PageResponse;
import com.libo.inventory.common.contracts.SubmissionImageInfo;
import java.util.List;
import org.springframework.core.ParameterizedTypeReference;
import com.libo.inventory.common.http.ServiceRestClients;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.Map;
import java.util.function.Supplier;

@Component
public class SubmissionClient {
    // TODO: 为 Approval → Submission 的 HTTP 调用增加熔断，审批结果不确定时保留对账流程。
    private final RestClient client;

    public SubmissionClient(@Value("${submission-service.base-url}") String baseUrl) {
        client = ServiceRestClients.create(baseUrl);
    }

    public PageResponse<PendingItem> pending(OAuth2AccessToken token, Long storeId, int page, int size) {
        var result = call(() -> client.get()
                    .uri(uri -> uri.path("/api/adjustment-requests/pending")
                            .queryParamIfPresent("storeId", Optional.ofNullable(storeId))
                            .queryParam("page", page).queryParam("size", size).build())
                    .headers(headers -> headers.setBearerAuth(token.getTokenValue()))
                    .retrieve().body(new ParameterizedTypeReference<PageResponse<PendingItem>>() {}));
        if (result.content() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        }
        return result;
    }

    public DecisionResponse snapshot(OAuth2AccessToken token, UUID id) {
        return call(() -> client.get().uri("/api/adjustment-requests/{id}/approval-snapshot", id)
                .headers(h -> h.setBearerAuth(token.getTokenValue())).retrieve().body(DecisionResponse.class));
    }

    public record ApprovalDetail(UUID requestId, Long storeId, String status, Instant submittedAt,
                                 Long approvalVersion, Long employeeId, Long productId, String requestType,
                                 Integer quantity, String description, List<SubmissionImageInfo> images) {}

    public ApprovalDetail detail(OAuth2AccessToken token, UUID id) {
        return call(() -> client.get()
                .uri("/api/adjustment-requests/{id}/approval-snapshot?includeImages=true", id)
                .headers(h -> h.setBearerAuth(token.getTokenValue()))
                .retrieve().body(ApprovalDetail.class));
    }

    public DecisionResponse inspect(OAuth2AccessToken token, UUID id, UUID op) {
        return call(() -> client.get().uri("/internal/adjustment-requests/{id}/operations/{op}", id, op)
                .headers(h -> h.setBearerAuth(token.getTokenValue())).retrieve().body(DecisionResponse.class));
    }

    public DecisionResponse invalidate(OAuth2AccessToken token, UUID id, UUID op, long version) {
        return call(() -> client.post().uri("/internal/adjustment-requests/{id}/operations/{op}/invalidate", id, op)
                .header("Approval-Version", Long.toString(version))
                .headers(h -> h.setBearerAuth(token.getTokenValue())).retrieve().body(DecisionResponse.class));
    }

    public DecisionResponse decide(OAuth2AccessToken token, UUID id, UUID op, long version, String reason) {
        return call(() -> {
            var request = client.post().uri("/api/adjustment-requests/{id}/{action}", id,
                            reason == null ? "approve" : "reject")
                    .header("Idempotency-Key", op.toString())
                    .header("Approval-Version", Long.toString(version))
                    .headers(h -> h.setBearerAuth(token.getTokenValue()));
            if (reason != null) {
                request.body(Map.of("description", reason));
            }
            return request.retrieve().body(DecisionResponse.class);
        });
    }

    private <T> T call(Supplier<T> request) {
        try {
            T result = request.get();
            if (result == null) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
            }
            return result;
        } catch (RestClientResponseException ex) {
            throw new ResponseStatusException(switch (ex.getStatusCode().value()) {
                case 400 -> HttpStatus.BAD_REQUEST;
                case 403 -> HttpStatus.FORBIDDEN;
                case 404 -> HttpStatus.NOT_FOUND;
                case 409 -> HttpStatus.CONFLICT;
                default -> HttpStatus.BAD_GATEWAY;
            });
        } catch (RestClientException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        }
    }

    public record DecisionResponse(UUID requestId, Long storeId, String status, Instant submittedAt,
                                   String rejectionDescription, UUID operationId, Long managerId,
                                   Instant decidedAt, Long approvalVersion,
                                   Long employeeId, Long productId, String requestType,
                                   Integer quantity, String description) {}

    public record PendingItem(UUID requestId, long employeeId, long storeId, long productId,
                              String requestType, int quantity, String description, String status,
                              Instant submittedAt) {}
}
