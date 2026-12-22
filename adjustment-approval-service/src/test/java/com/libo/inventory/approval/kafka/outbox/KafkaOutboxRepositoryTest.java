package com.libo.inventory.approval.kafka.outbox;

import com.libo.inventory.common.contracts.kafka.AdjustmentApprovedData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.junit.jupiter.api.AfterEach;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class KafkaOutboxRepositoryTest {
    private final SingleConnectionDataSource db = new SingleConnectionDataSource("jdbc:h2:mem:;MODE=MySQL", true);
    private final JdbcTemplate jdbc = new JdbcTemplate(db);
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final KafkaOutboxRepository records = new KafkaOutboxRepository(jdbc, mapper, "approved");
    private final AdjustmentApprovedData data = new AdjustmentApprovedData(UUID.randomUUID(), UUID.randomUUID(), 1, 2, 3, 4,
            5, "damaged", "APPROVED", 0L, Instant.EPOCH, Instant.EPOCH.plusSeconds(5));
    private String id;

    @AfterEach
    void close() {
        db.destroy();
    }

    @BeforeEach
    void setup() throws IOException {
        jdbc.execute("CREATE TABLE approval_records(operation_id CHAR(36) PRIMARY KEY)");
        jdbc.update("INSERT INTO approval_records VALUES (?)", data.operationId().toString());
        String ddl = Files.readString(Path.of("sql/v4-kafka-outbox.sql"));
        // H2 stores a bound string in JSON as a quoted scalar. Keep the serialized text instead.
        jdbc.execute(ddl.substring(ddl.indexOf("CREATE TABLE"), ddl.indexOf(" ENGINE="))
                .replace("payload JSON", "payload VARCHAR").replace(" CHARACTER SET ascii COLLATE ascii_bin", "")
                .replace(" CHARACTER SET ascii", ""));
        records.save(data);
        id = records.due(1).getFirst();
    }

    @Test
    void oneEventPerOperationAndStablePayloadAcrossRetries() {
        assertThrows(DuplicateKeyException.class, () -> records.save(data));
        var event = records.claim(id, 60).orElseThrow();
        assertEquals("3:4", event.messageKey());
        var json = mapper.readTree(event.payload());
        assertEquals(2, json.get("eventVersion").asInt());
        assertFalse(json.get("data").has("requestType"));
        assertEquals(id, json.get("eventId").asString());
        assertEquals(5, json.get("data").get("quantity").asInt());
        assertTrue(records.markFailure(event, "timeout", 60));
        assertTrue(records.due(1).isEmpty());
        jdbc.update("UPDATE kafka_outbox_events SET next_retry_at=CURRENT_TIMESTAMP(6)");
        var retry = records.claim(id, 60).orElseThrow();
        assertEquals(event.payload(), retry.payload());
        assertEquals(1, retry.retryCount());
        assertTrue(records.markFailure(retry, "timeout", null));
        assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM kafka_outbox_events", String.class));
        assertTrue(records.due(1).isEmpty());
    }

    @Test
    void expiredOwnerCannotOverwriteNewLease() {
        var first = records.claim(id, 60).orElseThrow();
        assertTrue(records.claim(id, 60).isEmpty());
        jdbc.update("UPDATE kafka_outbox_events SET locked_until=CURRENT_TIMESTAMP(6)");
        assertFalse(records.markSent(first));
        var second = records.claim(id, 60).orElseThrow();
        assertFalse(records.markFailure(first, "timeout", 5));
        assertTrue(records.markSent(second));
        assertTrue(records.due(1).isEmpty());
        assertNotNull(jdbc.queryForObject("SELECT published_at FROM kafka_outbox_events", Instant.class));
    }
}
