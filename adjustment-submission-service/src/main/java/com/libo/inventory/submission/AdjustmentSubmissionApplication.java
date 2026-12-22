package com.libo.inventory.submission;

import com.libo.inventory.common.http.HttpCircuitBreakers;
import com.libo.inventory.common.http.HttpRateLimiters;
import com.libo.inventory.common.http.HttpRetries;
import com.libo.inventory.submission.entity.SubmissionImage;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.orm.jpa.persistenceunit.ManagedClassNameFilter;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@EnableConfigurationProperties({HttpCircuitBreakers.class, HttpRetries.class, HttpRateLimiters.class})
public class AdjustmentSubmissionApplication {

    // Keep schema validation for existing tables when the optional image table is absent.
    @Bean
    @ConditionalOnProperty(name = "storage.image.enabled", havingValue = "false", matchIfMissing = true)
    ManagedClassNameFilter excludeDisabledImageEntity() {
        return name -> !SubmissionImage.class.getName().equals(name);
    }

    public static void main(String[] args) {
        SpringApplication.run(AdjustmentSubmissionApplication.class, args);
    }
}

