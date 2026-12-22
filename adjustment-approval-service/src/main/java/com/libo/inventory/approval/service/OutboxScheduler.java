package com.libo.inventory.approval.service;

import com.libo.inventory.approval.repository.ApprovalRecordRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
public class OutboxScheduler {
    private static final Logger log = LoggerFactory.getLogger(OutboxScheduler.class);
    private final ApprovalRecordRepository records;
    private final AdjustmentApprovalService service;
    private final int successDays;
    private final int failureDays;

    public OutboxScheduler(ApprovalRecordRepository records, AdjustmentApprovalService service,
                           @Value("${approval.cleanup.success-days:30}") int successDays,
                           @Value("${approval.cleanup.failure-days:90}") int failureDays) {
        if (successDays < 1 || failureDays < 1) {
            throw new IllegalArgumentException("Task retention must be positive");
        }
        this.records = records;
        this.service = service;
        this.successDays = successDays;
        this.failureDays = failureDays;
    }

    @Scheduled(fixedDelayString = "${approval.outbox.interval-ms:30000}",
            initialDelayString = "${approval.outbox.initial-delay-ms:30000}")
    public void reconcile() {
        for (var id : records.due()) {
            try {
                service.check(id);
            } catch (RuntimeException ex) {
                log.warn("Reconciliation deferred for {} ({})", id, ex.getClass().getSimpleName());
            }
        }
    }

    @Scheduled(cron = "${approval.cleanup.cron:0 0 3 * * *}")
    public void cleanup() {
        // Bound each run so reconciliation cannot be starved by a large backlog.
        for (int batch = 0; batch < 20; batch++) {
            if (records.clean(successDays, failureDays) < 500) {
                break;
            }
        }
    }
}
