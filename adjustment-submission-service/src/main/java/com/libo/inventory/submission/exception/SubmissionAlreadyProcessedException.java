package com.libo.inventory.submission.exception;

import com.libo.inventory.submission.enums.AdjustmentStatus;

public class SubmissionAlreadyProcessedException extends RuntimeException {
    public SubmissionAlreadyProcessedException(AdjustmentStatus currentStatus) {
        super("申请当前状态为 " + currentStatus + "，只能处理 PENDING 申请");
    }
}
