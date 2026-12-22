package com.libo.inventory.submission.config;

import com.libo.inventory.submission.exception.TestDataCleanupUnavailableException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;


@Component
public class TestDataCleanupAccess implements HandlerInterceptor {
    private final boolean enabled;

    public TestDataCleanupAccess(
            @Value("${test-data.cleanup.enabled:true}") boolean enabled) {
        this.enabled = enabled;
    }

    public void requireAvailable() {
        if (!enabled) {
            throw new TestDataCleanupUnavailableException();
        }
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // 在 UUID 参数转换之前检查开关，显式关闭时返回404。
        requireAvailable();
        return true;
    }
}
