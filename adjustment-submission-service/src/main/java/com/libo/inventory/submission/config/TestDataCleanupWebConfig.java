package com.libo.inventory.submission.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class TestDataCleanupWebConfig implements WebMvcConfigurer {
    private final TestDataCleanupAccess cleanupAccess;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(cleanupAccess).addPathPatterns("/api/test-data/**");
    }
}
