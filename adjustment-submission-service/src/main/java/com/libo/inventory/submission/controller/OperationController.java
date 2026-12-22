package com.libo.inventory.submission.controller;

import com.libo.inventory.submission.dto.AdjustmentSubmissionResponse;
import com.libo.inventory.submission.service.AdjustmentSubmissionService;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/internal/adjustment-requests/{id}/operations/{op}")
public class OperationController {
    private final AdjustmentSubmissionService service;

    @GetMapping
    public AdjustmentSubmissionResponse inspect(@PathVariable("id") UUID id, @PathVariable("op") UUID op) {
        return service.inspect(id, op);
    }

    @PostMapping("/invalidate")
    public AdjustmentSubmissionResponse invalidate(@PathVariable("id") UUID id, @PathVariable("op") UUID op,
            @RequestHeader("Approval-Version") @Min(0) long version) {
        return service.invalidate(id, op, version);
    }
}
