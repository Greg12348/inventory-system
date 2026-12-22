package com.libo.inventory.submission.controller;

import com.libo.inventory.common.web.Pagination;
import com.libo.inventory.submission.security.CurrentEmployee;
import com.libo.inventory.submission.dto.AdjustmentSubmissionRequest;
import com.libo.inventory.submission.dto.AdjustmentSubmissionResponse;
import com.libo.inventory.submission.dto.AdjustmentSubmissionHistoryItem;
import com.libo.inventory.common.web.PageResponse;
import com.libo.inventory.submission.dto.RejectSubmissionRequest;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import com.libo.inventory.submission.service.AdjustmentSubmissionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import org.springframework.format.annotation.DateTimeFormat;
import com.libo.inventory.submission.enums.AdjustmentStatus;
import java.util.UUID;

@RestController
@RequestMapping("/api/adjustment-requests")
@RequiredArgsConstructor
public class AdjustmentSubmissionController {
    private final AdjustmentSubmissionService submissionService;

    @GetMapping("/{requestId}")
    public AdjustmentSubmissionHistoryItem getById(@PathVariable("requestId") UUID requestId) {
        return submissionService.getById(requestId);
    }

    @PostMapping("/{requestId}/cancel")
    public AdjustmentSubmissionResponse cancel(@PathVariable("requestId") UUID requestId) {
        return submissionService.cancel(requestId, CurrentEmployee.id());
    }

    @PostMapping("/{requestId}/approve")
    public AdjustmentSubmissionResponse approve(@PathVariable("requestId") UUID requestId,
            @RequestHeader("Idempotency-Key") UUID operationId,
            @RequestHeader("Approval-Version") @Min(0) long version) {
        return submissionService.approve(requestId, operationId, version);
    }

    @PostMapping("/{requestId}/reject")
    public AdjustmentSubmissionResponse reject(@PathVariable("requestId") UUID requestId,
                                               @RequestHeader("Idempotency-Key") UUID operationId,
                                               @RequestHeader("Approval-Version") @Min(0) long version,
                                               @Valid @RequestBody RejectSubmissionRequest request) {
        return submissionService.reject(requestId, request.getDescription(), operationId, version);
    }

    @GetMapping("/{requestId}/approval-snapshot")
    public AdjustmentSubmissionResponse snapshot(@PathVariable("requestId") UUID id,
            @RequestParam(name = "includeImages", defaultValue = "false") boolean includeImages) {
        return submissionService.snapshot(id, includeImages);
    }

    @GetMapping("/pending")
    public PageResponse<AdjustmentSubmissionHistoryItem> listPending(
            @RequestParam(value = "storeId", required = false)
            @Positive(message = "storeId 必须大于 0") Long storeId,
            @RequestParam(value = "page", defaultValue = Pagination.DEFAULT_PAGE)
            @Min(value = Pagination.FIRST_PAGE, message = "page 不能小于 0") int page,
            @RequestParam(value = "size", defaultValue = Pagination.DEFAULT_SIZE)
            @Min(value = Pagination.MIN_SIZE, message = "size 必须大于 0")
            @Max(value = Pagination.MAX_SIZE, message = "size 不能超过 100") int size) {
        return submissionService.listPending(storeId, page, size);
    }

    @GetMapping
    public PageResponse<AdjustmentSubmissionHistoryItem> list(
            @RequestParam(value = "status", required = false) AdjustmentStatus status,
            @RequestParam(value = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(value = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(value = "page", defaultValue = Pagination.DEFAULT_PAGE)
            @Min(value = Pagination.FIRST_PAGE, message = "page 不能小于 0") int page,
            @RequestParam(value = "size", defaultValue = Pagination.DEFAULT_SIZE)
            @Min(value = Pagination.MIN_SIZE, message = "size 必须大于 0")
            @Max(value = Pagination.MAX_SIZE, message = "size 不能超过 100") int size) {
        return submissionService.listByEmployeeId(CurrentEmployee.id(), status, from, to, page, size);
    }

    @PostMapping(consumes = "application/json")
    public ResponseEntity<AdjustmentSubmissionResponse> submit(
            @Valid @RequestBody AdjustmentSubmissionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(submissionService.submit(request));
    }
}
