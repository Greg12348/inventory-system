package com.libo.inventory.submission.exception;

public class TestDataCleanupUnavailableException extends RuntimeException {
    public TestDataCleanupUnavailableException() {
        super("测试数据清理接口不可用");
    }
}
