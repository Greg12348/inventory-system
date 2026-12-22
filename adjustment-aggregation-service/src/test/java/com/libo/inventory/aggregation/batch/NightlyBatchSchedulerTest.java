package com.libo.inventory.aggregation.batch;

import java.time.Instant;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.CronTask;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.mockito.Mockito.verify;

import static org.junit.jupiter.api.Assertions.assertEquals;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "aggregation.batch.enabled=true")
class NightlyBatchSchedulerTest {
    @Autowired NightlyBatchScheduler scheduler;
    @MockitoBean NightlyBatchService service;
    @Autowired ScheduledAnnotationBeanPostProcessor schedules;

    @Test
    void registersDailyOneAmTrigger() {
        var task = schedules.getScheduledTasks().stream().map(t -> t.getTask())
                .filter(CronTask.class::isInstance).map(CronTask.class::cast).findFirst().orElseThrow();
        assertEquals("0 0 1 * * *", task.getExpression());
    }

    @Test
    void launchesUsingChicagoMidnightAfterSpringClockChange() throws Exception {
        var run = scheduler.launch(Instant.parse("2026-03-09T06:00:00Z"));
        assertEquals("COMPLETED", run.getStatus().name());
        verify(service).runThrough(LocalDate.of(2026, 3, 8));
        assertEquals(LocalDate.of(2026, 3, 8), run.getJobParameters().getLocalDate("businessDate"));
        assertEquals("2026-03-09T05:00:00Z", run.getJobParameters().getString("cutoffUtc"));
    }
}
