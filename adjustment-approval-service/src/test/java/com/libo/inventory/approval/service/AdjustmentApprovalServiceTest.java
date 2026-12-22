package com.libo.inventory.approval.service;

import com.libo.inventory.approval.client.SubmissionClient;
import com.libo.inventory.approval.repository.ApprovalRecordRepository;
import static org.mockito.Mockito.*;
import com.libo.inventory.approval.security.SubmissionTokenExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import java.util.UUID;
import java.time.Instant;
import java.util.Optional;
import java.util.List;
import com.libo.inventory.approval.repository.ApprovalRecordRepository.Operation;
import com.libo.inventory.approval.repository.ApprovalRecordRepository.Outcome;
import com.libo.inventory.approval.repository.ApprovalRecordRepository.Claim;
import com.libo.inventory.approval.security.ServiceTokens;

import static org.junit.jupiter.api.Assertions.*;

class AdjustmentApprovalServiceTest {
    private final Jwt manager = Jwt.withTokenValue("manager-token").header("alg", "RS256").subject("2001")
            .claim("roles", List.of("MANAGER")).claim("storeIds", List.of(1L)).build();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> query = new AtomicReference<>();
    private final AtomicReference<String> scope = new AtomicReference<>();
    private final AtomicReference<String> decisionPath = new AtomicReference<>();
    private final AtomicReference<String> decisionBody = new AtomicReference<>();
    private HttpServer server;
    private AdjustmentApprovalService service;
    private final ApprovalRecordRepository records = mock(ApprovalRecordRepository.class);
    private final AtomicReference<String> decisionJson = new AtomicReference<>();
    private final AtomicReference<String> operationHeader = new AtomicReference<>();
    private final AtomicReference<String> versionHeader = new AtomicReference<>();
    private final ServiceTokens tokens = mock(ServiceTokens.class);
    private static final Instant TIME = Instant.parse("2026-12-01T12:00:00Z");

    @BeforeEach
    void setup() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/oauth2/token", request -> {
            try (request) {
                String form = new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                var fields = java.util.Arrays.stream(form.split("&"))
                        .map(field -> java.net.URLDecoder.decode(field, StandardCharsets.UTF_8)).toList();
                if (!fields.contains("subject_token=manager-token")
                        || !fields.contains("audience=submission-service")
                        || !fields.contains("subject_token_type=urn:ietf:params:oauth:token-type:access_token")
                        || !fields.contains("grant_type=urn:ietf:params:oauth:grant-type:token-exchange")) {
                    request.sendResponseHeaders(400, -1);
                    return;
                }
                scope.set(java.util.Arrays.stream(form.split("&")).filter(p -> p.startsWith("scope="))
                        .findFirst().orElseThrow().substring(6));
                var body = """
                        {"access_token":"delegated","token_type":"Bearer","expires_in":120,"scope":"%s"}
                        """.formatted(scope.get()).getBytes(StandardCharsets.UTF_8);
                request.getResponseHeaders().set("Content-Type", "application/json");
                request.sendResponseHeaders(200, body.length);
                request.getResponseBody().write(body);
            }
        });
        server.createContext("/api/adjustment-requests/pending", request -> {
            try (request) {
                authorization.set(request.getRequestHeaders().getFirst("Authorization"));
                query.set(request.getRequestURI().getQuery());
                if (query.get().contains("storeId=2")) {
                    request.sendResponseHeaders(403, -1);
                    return;
                }
                var body = """
                        {"content":[{"requestId":"45e48053-d3b5-4035-9f69-c2d62f07eaa4",
                         "employeeId":1001,"storeId":1,"productId":2,"requestType":"DAMAGE",
                         "status":"PENDING","quantity":5,"description":"damaged",
                         "submittedAt":"2026-12-01T12:00:00Z"}],
                         "page":1,"size":1,"totalElements":3,"totalPages":3}
                        """.getBytes(StandardCharsets.UTF_8);
                request.getResponseHeaders().set("Content-Type", "application/json");
                request.sendResponseHeaders(200, body.length);
                request.getResponseBody().write(body);
            }
        });
        server.createContext("/api/adjustment-requests/", request -> {
            try (request) {
                authorization.set(request.getRequestHeaders().getFirst("Authorization"));
                if (request.getRequestMethod().equals("GET")) {
                    query.set(request.getRequestURI().getQuery());
                    String id = request.getRequestURI().getPath().split("/")[3];
                    byte[] snapshot = """
                            {"requestId":"%s","storeId":1,"approvalVersion":3,"status":"PENDING","submittedAt":"%s",
                             "employeeId":1001,"productId":101,"requestType":"DAMAGE","quantity":5,"description":"damaged"}
                            """.formatted(id, TIME).getBytes(StandardCharsets.UTF_8);
                    request.getResponseHeaders().set("Content-Type", "application/json");
                    if ("includeImages=true".equals(query.get())) {
                        snapshot = new String(snapshot, StandardCharsets.UTF_8).stripTrailing().replaceFirst("}$", """
                                ,"images":[{"id":"00000000-0000-0000-0000-000000000001","fileName":"damage.jpg",
                                "contentType":"image/jpeg","fileSize":123,"displayOrder":1}]}
                                """).getBytes(StandardCharsets.UTF_8);
                    }
                    request.sendResponseHeaders(200, snapshot.length);
                    request.getResponseBody().write(snapshot);
                    return;
                }
                operationHeader.set(request.getRequestHeaders().getFirst("Idempotency-Key"));
                versionHeader.set(request.getRequestHeaders().getFirst("Approval-Version"));
                decisionPath.set(request.getRequestMethod() + " " + request.getRequestURI().getPath());
                decisionBody.set(new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                if (decisionJson.get() == null) {
                    request.sendResponseHeaders(409, -1);
                    return;
                }
                byte[] body = decisionJson.get().replace("OPERATION", operationHeader.get()).getBytes(StandardCharsets.UTF_8);
                request.getResponseHeaders().set("Content-Type", "application/json");
                request.sendResponseHeaders(200, body.length);
                request.getResponseBody().write(body);
            }
        });
        server.start();
        var base = "http://127.0.0.1:" + server.getAddress().getPort();
        service = new AdjustmentApprovalService(
                new SubmissionTokenExchange("test-only", base + "/oauth2/token", "submission-service"),
                new SubmissionClient(base), records, tokens);
    }

    @Test
    void detailRequestsImagesWithDelegatedReadScope() {
        var id = UUID.randomUUID();
        var detail = service.detail(manager, id);
        assertEquals("damage.jpg", detail.images().getFirst().fileName());
        assertEquals(id, detail.requestId());
        assertEquals("includeImages=true", query.get());
        assertEquals("submission.pending.read", scope.get());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void usesDelegatedTokenAndReturnsPage() {
        var result = service.listPending(manager, null, 1, 1);
        assertEquals("submission.pending.read", scope.get());
        assertEquals("Bearer delegated", authorization.get());
        assertEquals("page=1&size=1", query.get());
        assertEquals("2001", result.principalName());
        assertEquals(5, result.items().getFirst().quantity());
        assertEquals(3, result.totalElements());
        assertEquals(3, result.totalPages());
        verifyNoInteractions(records);
    }

    @Test
    void forwardsStoreAndPreservesDenial() {
        var ex = assertThrows(ResponseStatusException.class, () -> service.listPending(manager, 2L, 0, 20));
        assertEquals(403, ex.getStatusCode().value());
        assertEquals("storeId=2&page=0&size=20", query.get());
    }

    private void prepare(UUID request, String decision, String reason) {
        var current = new AtomicReference<Operation>();
        when(records.claim(any(), eq(Claim.FIRST), eq(0L))).thenAnswer(call -> {
            current.set(new Operation(call.getArgument(0), request, 2001, 1, 3, decision, reason,
                    TIME, null, "PROCESSING", "EXECUTING", 1, 0, false));
            return Optional.of(current.get());
        });
        when(records.find(any())).thenAnswer(call -> Optional.of(current.get()));
    }

    @Test
    void persistsBothDecisionsUsingTheAuthenticatedManagerAndActualStore() {
        for (boolean approve : List.of(true, false)) {
            UUID id = UUID.randomUUID();
            String expected = approve ? "APPROVED" : "REJECTED";
            String reason = approve ? null : "reason";
            prepare(id, expected, reason);
            decisionJson.set("""
                    {"requestId":"%s","operationId":"OPERATION","storeId":1,"managerId":2001,
                     "approvalVersion":3,"submittedAt":"%s","decidedAt":"%s","status":"%s",
                     "rejectionDescription":%s}
                    """.formatted(id, TIME, TIME, expected, approve ? "null" : "\"reason\""));
            service.submit(manager, id, "key-" + expected, approve, approve ? null : "  reason  ");
            UUID op = UUID.fromString(operationHeader.get());
            verify(records).create(op, "key-" + expected, id, 2001L, 1L, 3L, TIME, expected, reason,
                    new ApprovalRecordRepository.AdjustmentDetails(1001, 101, "DAMAGE", 5, "damaged"));
            verify(records).finish(argThat(row -> row.id().equals(op)), eq(Outcome.SUCCESS), eq(TIME), isNull());
            assertEquals("3", versionHeader.get());
            assertEquals(approve ? "submission.approve" : "submission.reject", scope.get());
            assertEquals("POST /api/adjustment-requests/" + id + (approve ? "/approve" : "/reject"), decisionPath.get());
            assertEquals("Bearer delegated", authorization.get());
            assertEquals(approve ? "" : "{\"description\":\"reason\"}", decisionBody.get());
        }
    }

    @Test
    void missingStoreLeavesTheCommandForReconciliation() {
        UUID id = UUID.randomUUID();
        prepare(id, "APPROVED", null);
        decisionJson.set("""
                {"requestId":"%s","status":"APPROVED"}
                """.formatted(id));
        service.submit(manager, id, "approval", true, null);
        verify(records).finish(any(), eq(Outcome.RETRY), isNull(), eq("INVALID_RESPONSE"));
    }

    @Test
    void clientKeyCannotChangeDecision() {
        UUID id = UUID.randomUUID();
        var row = new Operation(UUID.randomUUID(), id, 2001, 1, 3, "APPROVED", null,
                TIME, TIME, "COMPLETED", null, 0, 0, false);
        when(records.byKey(2001, "key")).thenReturn(Optional.of(row));
        assertEquals("APPROVED", service.submit(manager, id, "key", true, null).status());
        var ex = assertThrows(ResponseStatusException.class,
                () -> service.submit(manager, id, "key", false, "reason"));
        assertEquals(409, ex.getStatusCode().value());
        assertNull(decisionPath.get());
    }

    @Test
    void invalidDenialDoesNotRequestAToken() {
        for (String reason : new String[]{null, " ", "x".repeat(501)}) {
            var ex = assertThrows(ResponseStatusException.class, () -> service.submit(manager, UUID.randomUUID(), "key", false, reason));
            assertEquals(400, ex.getStatusCode().value());
        }
        assertNull(scope.get());
    }

    @Test
    void invalidPageIsRejectedLocally() {
        var ex = assertThrows(ResponseStatusException.class, () -> service.listPending(manager, null, 0, 101));
        assertEquals(400, ex.getStatusCode().value());
        assertNull(query.get());
    }
}
