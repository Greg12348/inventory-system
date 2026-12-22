package com.libo.inventory.approval.monitor;

import com.libo.inventory.approval.repository.ApprovalRecordRepository.ApprovalCompleted;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class ApprovalMetrics {
    private final Counter approved;

    public ApprovalMetrics(MeterRegistry registry) {
        approved = registry.counter("approval.approved");
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void recordApproved(ApprovalCompleted event) {
        approved.increment();
    }
}
