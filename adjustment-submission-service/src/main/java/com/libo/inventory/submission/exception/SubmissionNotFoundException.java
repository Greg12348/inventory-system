package com.libo.inventory.submission.exception;

import java.util.UUID;

public class SubmissionNotFoundException extends RuntimeException {
    public SubmissionNotFoundException(UUID requestId) {
        super("申请 " + requestId + " 不存在");
    }
}
