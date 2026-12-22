package com.libo.inventory.aggregation.batch;

import java.time.Instant;
import java.time.ZoneId;

import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "aggregation.batch.enabled", havingValue = "true")
class NightlyBatchScheduler {
    private final JobOperator operator;
    private final Job nightlyBatch;
    private final ZoneId zone;

    NightlyBatchScheduler(JobOperator operator, Job nightlyBatch,
                          @Value("${aggregation.batch.zone}") ZoneId zone) {
        this.operator = operator;
        this.nightlyBatch = nightlyBatch;
        this.zone = zone;
    }

    @Scheduled(cron = "${aggregation.batch.cron}", zone = "${aggregation.batch.zone}")
    void schedule() throws Exception {
        launch(Instant.now());
    }

    JobExecution launch(Instant now) throws Exception {
        var today = now.atZone(zone).toLocalDate();
        var parameters = new JobParametersBuilder()
                .addLocalDate("businessDate", today.minusDays(1))
                .addString("cutoffUtc", today.atStartOfDay(zone).toInstant().toString(), false)
                .toJobParameters();
        return operator.start(nightlyBatch, parameters);
    }
}
