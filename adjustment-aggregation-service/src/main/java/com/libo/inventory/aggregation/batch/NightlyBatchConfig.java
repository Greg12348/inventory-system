package com.libo.inventory.aggregation.batch;

import java.time.LocalDate;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "aggregation.batch.enabled", havingValue = "true")
class NightlyBatchConfig {
    @Bean
    Job nightlyBatch(JobRepository repository, NightlyBatchService service) {
        var step = new StepBuilder("prepareBatches", repository)
                .tasklet((contribution, context) -> {
                    var params = context.getStepContext().getJobParameters();
                    service.runThrough((LocalDate) params.get("businessDate"));
                    return RepeatStatus.FINISHED;
                }).build();
        return new JobBuilder("nightlyBatch", repository).start(step).build();
    }
}
