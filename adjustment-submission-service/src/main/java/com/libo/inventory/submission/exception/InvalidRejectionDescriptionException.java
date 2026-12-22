package com.libo.inventory.submission.exception;

public class InvalidRejectionDescriptionException extends RuntimeException {
    public InvalidRejectionDescriptionException() {
        super("拒绝原因不能为空，且不能超过 500 字符");
    }
}
