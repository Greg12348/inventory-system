package com.libo.inventory.aggregation.kafka;

import com.libo.inventory.aggregation.repository.ApprovedAdjustmentRepository;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:23380/aggregation?sslMode=DISABLED&allowPublicKeyRetrieval=true&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "spring.datasource.username=aggregation_it", "spring.datasource.password=${IT_DB_PASSWORD}"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AdjustmentApprovedListenerIT {
    @Autowired AdjustmentApprovedListener listener;
    @Autowired ApprovedAdjustmentRepository repository;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    private String payload;

    @BeforeAll
    void setup() throws Exception {
        assertTrue(jdbc.queryForList("SHOW TABLES").isEmpty(), "Requires an empty disposable test schema");
        new ResourceDatabasePopulator(new FileSystemResource("sql/init-aggregation.sql"))
                .execute(jdbc.getDataSource());
        payload = new ClassPathResource("kafka/adjustment-approved-v1.json")
                .getContentAsString(StandardCharsets.UTF_8);
    }

    @BeforeEach
    void clearTestData() {
        jdbc.update("DELETE FROM approved_adjustments");
        jdbc.update("DELETE FROM aggregation_batches");
    }

    private void consume(String body) {
        listener.consume(new ConsumerRecord<>("inventory.adjustment.approved", 0, 1, "1:101", body));
    }

    private int count() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM approved_adjustments", Integer.class);
    }

    @Test
    void v2WithoutRequestTypeCanBeStoredAndReplayed() {
        var event = (ObjectNode) mapper.readTree(payload);
        event.put("eventVersion", 2);
        ((ObjectNode) event.get("data")).remove("requestType");
        consume(event.toString());
        consume(event.toString());
        assertEquals(1, count());
        assertEquals(2, jdbc.queryForObject("SELECT event_version FROM approved_adjustments", Integer.class));
    }

    @Test
    void redeliveryAfterDatabaseCommitWithoutOffsetCommitCountsAdjustmentOnce() {
        var record = new ConsumerRecord<>("inventory.adjustment.approved", 0, 42L, "1:101", payload);
        listener.consume(record);
        assertEquals(1, count());

        // Simulate losing the offset commit. A new listener receives the same partition and offset.
        var restarted = new AdjustmentApprovedListener(mapper, repository);
        restarted.consume(record);
        assertEquals(1, count());
        assertEquals(5, jdbc.queryForObject("SELECT SUM(quantity) FROM approved_adjustments", Integer.class));

        // A distinct approval for the same store and product must still count.
        var next = (ObjectNode) mapper.readTree(payload);
        next.put("eventId", UUID.randomUUID().toString());
        var data = (ObjectNode) next.get("data");
        data.put("requestId", UUID.randomUUID().toString());
        data.put("operationId", UUID.randomUUID().toString());
        restarted.consume(new ConsumerRecord<>(record.topic(), record.partition(), 43L, record.key(), next.toString()));
        assertEquals(2, count());
        assertEquals(10, jdbc.queryForObject("SELECT SUM(quantity) FROM approved_adjustments", Integer.class));
    }

    @Test
    void concurrentReplayStoresOneUnassignedRow() throws Exception {
        var start = new CyclicBarrier(2);
        Callable<Void> task = () -> {
            start.await(5, TimeUnit.SECONDS);
            consume(payload);
            return null;
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(task);
            var second = executor.submit(task);
            first.get(20, TimeUnit.SECONDS);
            second.get(20, TimeUnit.SECONDS);
        }
        assertEquals(1, count());
        assertEquals("包装破损", jdbc.queryForObject("""
                SELECT description FROM approved_adjustments
                WHERE batch_id IS NULL AND quantity=5 AND approval_version=0
                  AND decided_at='2026-12-12 10:00:45.123456'
                """, String.class));
    }

    @Test
    void replayDoesNotResetBatch() {
        consume(payload);
        jdbc.update("INSERT INTO aggregation_batches(batch_id,business_date,cutoff_at) VALUES ('b1',CURRENT_DATE,NOW(6))");
        jdbc.update("UPDATE approved_adjustments SET batch_id='b1'");
        consume(payload);
        assertEquals("b1", jdbc.queryForObject("SELECT batch_id FROM approved_adjustments", String.class));
    }

    @Test
    void conflictsAreNotAcknowledgedAsReplays() {
        consume(payload);
        ObjectNode event = (ObjectNode) mapper.readTree(payload);
        ObjectNode data = (ObjectNode) event.get("data");
        data.put("quantity", 6);
        assertThrows(IllegalStateException.class, () -> consume(event.toString()));
        data.put("quantity", 5);
        event.put("eventId", UUID.randomUUID().toString());
        data.put("requestId", UUID.randomUUID().toString());
        assertThrows(IllegalStateException.class, () -> consume(event.toString()));
        data.put("requestId", mapper.readTree(payload).get("data").get("requestId").asString());
        data.put("operationId", UUID.randomUUID().toString());
        assertThrows(IllegalStateException.class, () -> consume(event.toString()));
        assertEquals(1, count());
        assertEquals(5, jdbc.queryForObject("SELECT quantity FROM approved_adjustments", Integer.class));
    }

    @Test
    void mismatchedKeyCannotReachDatabase() {
        assertThrows(IllegalArgumentException.class, () -> listener.consume(
                new ConsumerRecord<>("inventory.adjustment.approved", 0, 1, "2:101", payload)));
        assertEquals(0, count());
    }

    @Test
    void databaseFailurePropagatesAndReplayCanSucceed() {
        jdbc.execute("ALTER TABLE approved_adjustments ADD CONSTRAINT fail_insert CHECK(quantity <> 5)");
        try {
            var failure = assertThrows(DataAccessException.class, () -> consume(payload));
            var sql = assertInstanceOf(java.sql.SQLException.class, failure.getMostSpecificCause());
            assertEquals(3819, sql.getErrorCode()); // MySQL ER_CHECK_CONSTRAINT_VIOLATED
            assertEquals(0, count());
        } finally {
            jdbc.execute("ALTER TABLE approved_adjustments DROP CHECK fail_insert");
        }
        consume(payload);
        assertEquals(1, count());
    }
}
