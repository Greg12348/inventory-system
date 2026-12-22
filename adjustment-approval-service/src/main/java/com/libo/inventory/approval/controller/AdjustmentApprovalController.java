package com.libo.inventory.approval.controller;

import com.libo.inventory.common.web.Pagination;
import com.libo.inventory.approval.client.SubmissionClient.ApprovalDetail;
import com.libo.inventory.approval.service.AdjustmentApprovalService;
import com.libo.inventory.approval.service.AdjustmentApprovalService.PendingResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import com.libo.inventory.approval.service.AdjustmentApprovalService.Progress;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.beans.factory.annotation.Value;
import java.util.UUID;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;

@RestController
@RequestMapping("/api/approvals")
public class AdjustmentApprovalController {
    private final AdjustmentApprovalService service;

    public AdjustmentApprovalController(AdjustmentApprovalService service) {
        this.service = service;
    }

    @GetMapping("/pending")
    public PendingResponse listPending(@AuthenticationPrincipal Jwt manager,
                                       @RequestParam(required = false) Long storeId,
                                       @RequestParam(defaultValue = Pagination.DEFAULT_PAGE) int page,
                                       @RequestParam(defaultValue = Pagination.DEFAULT_SIZE) int size) {
        return service.listPending(manager, storeId, page, size);
    }

    // TODO: GET /history -> listHistory(manager, storeId, decision, page, size)
    // 按 Manager 当前门店权限查询已完成的审批，支持门店和审批结果筛选。
    // 分页返回申请 ID、门店、商品、审批结果和决定时间，默认 page=0、size=20。

    @GetMapping("/{requestId}")
    public ApprovalDetail detail(@AuthenticationPrincipal Jwt manager, @PathVariable("requestId") UUID id) {
        return service.detail(manager, id);
    }

    @Value("${approval.resume.enabled:false}")
    private boolean resumeEnabled;

    @PostMapping("/operations/resume")
    public Object resume(@AuthenticationPrincipal Jwt manager) {
        if (!resumeEnabled) {
            return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_IMPLEMENTED, "审批任务恢复功能尚未启用。");
        }
        return service.resume(manager);
    }

    @GetMapping("/operations/{id}")
    public Progress status(@AuthenticationPrincipal Jwt manager, @PathVariable UUID id) {
        return service.status(manager, id);
    }

    @PostMapping("/operations/{id}/invalidate")
    public ResponseEntity<Progress> invalidate(@AuthenticationPrincipal Jwt caller, @PathVariable UUID id) {
        if (!"approval-admin".equals(caller.getSubject())
                || !"approval-admin".equals(caller.getClaimAsString("client_id"))
                || !"client_credentials".equals(caller.getClaimAsString("grant_type"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var result = service.invalidate(id);
        return ResponseEntity.status("MANUAL_REVIEW".equals(result.processStatus()) ? 202 : 200).body(result);
    }

    @PostMapping("/{requestId}/approve")
    public ResponseEntity<Progress> approve(@AuthenticationPrincipal Jwt manager, @PathVariable UUID requestId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return response(service.submit(manager, requestId, key, true, null));
    }

    @PostMapping("/{requestId}/deny")
    public ResponseEntity<Progress> deny(@AuthenticationPrincipal Jwt manager, @PathVariable UUID requestId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody Denial denial) {
        return response(service.submit(manager, requestId, key, false, denial.description()));
    }

    private ResponseEntity<Progress> response(Progress result) {
        int code = switch (result.processStatus()) {
            case "COMPLETED" -> 200;
            case "FAILED" -> 409;
            default -> 202;
        };
        return ResponseEntity.status(code).header("Location", "/api/approvals/operations/" + result.operationId())
                .body(result);
    }

    public record Denial(String description) {}
}
