package com.libo.inventory.submission.exception;

public class InvalidNotificationQueryException extends RuntimeException {
    public InvalidNotificationQueryException() {
        super("employeeId 必须为正数，page 不能小于0，size 必须在1到100之间");
    }
}
