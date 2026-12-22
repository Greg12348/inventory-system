package com.libo.inventory.submission.config;

import com.libo.inventory.submission.mongo.repository.AdjustmentTemplateRepository;
import com.libo.inventory.submission.repository.AdjustmentSubmissionRepository;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;

@Configuration(proxyBeanMethods = false)
@EnableJpaRepositories(basePackageClasses = AdjustmentSubmissionRepository.class)
public class PersistenceConfig {
    @Configuration(proxyBeanMethods = false)
    @Profile("mongo")
    @EnableMongoRepositories(basePackageClasses = AdjustmentTemplateRepository.class)
    static class MongoRepositories {}
}
