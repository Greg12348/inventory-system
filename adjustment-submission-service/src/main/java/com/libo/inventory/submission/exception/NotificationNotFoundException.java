package com.libo.inventory.submission.exception;

public class NotificationNotFoundException extends RuntimeException {
    public NotificationNotFoundException() {
        super("该员工没有对应的通知");
    }
}
