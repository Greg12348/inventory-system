package com.libo.inventory.common.exception;

public final class RateLimitExceededException extends RuntimeException {
    public RateLimitExceededException() {
        super("请求过于频繁，请稍后重试");
    }
}
