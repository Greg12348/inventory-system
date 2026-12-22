package com.libo.inventory.submission.controller;

import com.libo.inventory.submission.service.TestDataCleanupService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/test-data/adjustment-requests")
@RequiredArgsConstructor
public class TestDataCleanupController {
    private final TestDataCleanupService cleanupService;

    /** Postman写入前只读检查；开关和有效期由现有拦截器检查。 */
    @GetMapping
    public ResponseEntity<Void> availability() {
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{requestId}")
    public ResponseEntity<Void> delete(@PathVariable("requestId") UUID requestId) {
        cleanupService.deleteSubmission(requestId);
        return ResponseEntity.noContent().build();
    }
}
