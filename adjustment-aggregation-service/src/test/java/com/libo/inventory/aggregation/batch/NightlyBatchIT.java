package com.libo.inventory.aggregation.batch;

import java.time.LocalDate;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.FileSystemResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:23380/aggregation?sslMode=DISABLED&allowPublicKeyRetrieval=true&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "spring.datasource.username=aggregation_it", "spring.datasource.password=${IT_DB_PASSWORD}",
        "aggregation.batch.enabled=true", "aggregation.batch.cron=-"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NightlyBatchIT {
    private final LocalDate date = LocalDate.of(2026, 12, 15);
    @Autowired JdbcTemplate jdbc;
    @Autowired NightlyBatchService service;
    @Autowired com.libo.inventory.aggregation.kafka.outbox.KafkaOutboxRepository outbox;
    @Autowired tools.jackson.databind.ObjectMapper mapper;
    @Autowired NightlyBatchScheduler scheduler;

    @BeforeAll
    void setup() {
        assertTrue(jdbc.queryForList("SHOW TABLES").isEmpty(), "Requires a disposable empty schema");
        new ResourceDatabasePopulator(new FileSystemResource("sql/init-aggregation.sql"))
                .execute(jdbc.getDataSource());
    }

    @BeforeEach
    void clear() {
        jdbc.update("DELETE FROM kafka_outbox_events");
        jdbc.update("DELETE FROM approved_adjustments");
        jdbc.update("DELETE FROM aggregation_batches");
    }

    @Test
    void concurrentTriggersCompleteOnlyOneEmptyBatch() throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> service.runThrough(date));
            var b = pool.submit(() -> service.runThrough(date));
            a.get(10, TimeUnit.SECONDS);
            b.get(10, TimeUnit.SECONDS);
        }
        var row = jdbc.queryForMap("SELECT * FROM aggregation_batches");
        assertEquals("COMPLETED", row.get("status"));
        assertNotNull(row.get("finished_at"));
        service.runThrough(date);
        assertEquals(row, jdbc.queryForMap("SELECT * FROM aggregation_batches"));
        assertTrue(jdbc.queryForList("SELECT * FROM kafka_outbox_events").isEmpty());
    }

    @Test
    void groupsAcrossDaysButSeparatesStoresAndProducts() {
        jdbc.update("""
                INSERT INTO aggregation_batches(batch_id,business_date,cutoff_at,status,finished_at)
                VALUES('old','2026-12-14','2026-12-15 06:00:00','COMPLETED',NOW())
                """);
        insert(1, 101, 30, "2026-12-13 10:00:00");
        jdbc.update("UPDATE approved_adjustments SET batch_id='old'");
        insert(1, 101, 5, "2026-12-14 12:00:00");
        insert(1, 101, 7, "2026-12-16 05:59:59.999999");
        insert(1, 102, 3, "2026-12-15 10:00:00");
        insert(2, 101, 4, "2026-12-15 10:00:00");
        insert(1, 101, 20, "2026-12-16 06:00:00");
        service.runThrough(date);
        service.runThrough(date);
        String id = jdbc.queryForObject("SELECT batch_id FROM aggregation_batches WHERE business_date=?",
                String.class, date);
        assertEquals(4L, jdbc.queryForObject("SELECT record_count FROM aggregation_batches WHERE batch_id=?",
                Long.class, id));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM approved_adjustments WHERE batch_id IS NULL",
                Integer.class));
        assertEquals(3, outbox.due(50).size());
        String eventId = jdbc.queryForObject("SELECT event_id FROM kafka_outbox_events WHERE message_key='1:101'",
                String.class);
        var event = outbox.claim(eventId, 60).orElseThrow();
        assertEquals("inventory.adjustment.aggregated", event.topic());
        var json = mapper.readTree(event.payload());
        assertEquals(eventId, json.get("eventId").asString());
        assertEquals("ADJUSTMENT_AGGREGATED", json.get("eventType").asString());
        assertEquals(1, json.get("eventVersion").asInt());
        assertDoesNotThrow(() -> java.time.Instant.parse(json.get("occurredAt").asString()));
        var data = json.get("data");
        assertEquals(id, data.get("batchId").asString());
        assertEquals(date.toString(), data.get("businessDate").asString());
        assertEquals(12, data.get("totalQuantity").asLong());
        assertEquals(2, data.get("adjustmentCount").asLong());
        assertTrue(outbox.markFailure(event, "timeout", 0));
        var retry = outbox.claim(eventId, 60).orElseThrow();
        assertEquals(event.payload(), retry.payload());
        assertEquals(event.messageKey(), retry.messageKey());
        assertFalse(outbox.markSent(event));
        assertTrue(outbox.markSent(retry));
        assertTrue(outbox.claim(eventId, 60).isEmpty());
    }

    private void insert(long store, long product, int quantity, String processedAt) {
        jdbc.update("""
                INSERT INTO approved_adjustments(event_id,event_version,request_id,operation_id,approval_version,
                    employee_id,manager_id,store_id,product_id,quantity,description,
                    submitted_at,decided_at,processed_at)
                VALUES(UUID(),1,UUID(),UUID(),0,1,2,?,?,?,'test',NOW(),NOW(),?)
                """, store, product, quantity, processedAt);
    }

    @Test
    void midnightBelongsToNextDayAndCatchUpDoesNotDuplicate() throws Exception {
        jdbc.update("""
                INSERT INTO approved_adjustments(event_id,event_version,request_id,operation_id,approval_version,
                    employee_id,manager_id,store_id,product_id,quantity,description,
                    submitted_at,decided_at,processed_at)
                VALUES(UUID(),1,UUID(),UUID(),0,1,2,1,101,5,'test',NOW(),NOW(),'2026-12-16 06:00:00')
                """);
        scheduler.launch(java.time.Instant.parse("2026-12-16T07:00:00Z"));
        assertEquals("COMPLETED", jdbc.queryForObject("SELECT status FROM aggregation_batches", String.class));
        service.runThrough(date.plusDays(3));
        service.runThrough(date.plusDays(3));
        assertEquals(java.util.Collections.nCopies(4, "COMPLETED"), jdbc.queryForList(
                "SELECT status FROM aggregation_batches ORDER BY business_date", String.class));
        assertEquals(date.plusDays(1), jdbc.queryForObject("""
                SELECT business_date FROM aggregation_batches JOIN approved_adjustments USING(batch_id)
                """, LocalDate.class));
        assertEquals(1, outbox.due(10).size());
    }

    @Test
    void rollbackThenRecoverOriginalIdentityBeforeNextDate() {
        insert(1, 101, 5, "2026-12-15 12:00:00");
        jdbc.execute("ALTER TABLE aggregation_batches ADD CONSTRAINT fail_finish CHECK(status <> 'COMPLETED')");
        try {
            assertThrows(DataAccessException.class, () -> service.runThrough(date));
        } finally {
            jdbc.execute("ALTER TABLE aggregation_batches DROP CHECK fail_finish");
        }
        assertTrue(outbox.due(10).isEmpty());
        assertNull(jdbc.queryForObject("SELECT batch_id FROM approved_adjustments", String.class));
        var failed = jdbc.queryForMap("SELECT * FROM aggregation_batches");
        assertEquals("FAILED", failed.get("status"));
        assertNotNull(failed.get("last_error"));
        service.runThrough(date.plusDays(1));
        var recovered = jdbc.queryForMap("SELECT * FROM aggregation_batches WHERE business_date=?", date);
        assertEquals(failed.get("batch_id"), recovered.get("batch_id"));
        assertEquals(failed.get("cutoff_at"), recovered.get("cutoff_at"));
        assertNull(recovered.get("last_error"));
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(*) FROM aggregation_batches WHERE status='COMPLETED'", Integer.class));
    }
}
