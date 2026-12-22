package com.libo.inventory.approval.kafka.outbox;

import com.libo.inventory.approval.client.SubmissionClient;
import com.libo.inventory.approval.repository.ApprovalRecordRepository;
import com.libo.inventory.approval.repository.ApprovalRecordRepository.*;
import com.libo.inventory.approval.security.ServiceTokens;
import com.libo.inventory.approval.service.AdjustmentApprovalService;
import com.libo.inventory.approval.monitor.ApprovalMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ApprovalCompletionTest {
    @Configuration
    @EnableTransactionManagement
    static class Transactions {}

    private final SingleConnectionDataSource db = new SingleConnectionDataSource("jdbc:h2:mem:;MODE=MySQL", true);
    private final JdbcTemplate jdbc = new JdbcTemplate(db);
    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final UUID id = UUID.randomUUID(), request = UUID.randomUUID();
    private final Instant submitted = Instant.parse("2026-12-12T10:00:00Z");
    private final Instant decided = submitted.plusSeconds(45);
    private ApprovalRecordRepository records;
    private final KafkaOutboxRepository delivery = mock();

    @BeforeEach
    void setup() throws Exception {
        org.springframework.test.context.support.TestPropertySourceUtils.addInlinedPropertiesToEnvironment(
                context, "approval.kafka.outbox.enabled=true");
        context.register(Transactions.class, ApprovalRecordRepository.class, ApprovalMetrics.class);
        context.registerBean(SimpleMeterRegistry.class, () -> new SimpleMeterRegistry());
        context.registerBean(JdbcTemplate.class, () -> jdbc);
        context.registerBean(DataSourceTransactionManager.class, () -> new DataSourceTransactionManager(db));
        context.registerBean(KafkaOutboxRepository.class, () -> new KafkaOutboxRepository(jdbc, mapper, "approved"));
        context.registerBean(KafkaOutboxScheduler.class, () ->
                new KafkaOutboxScheduler(delivery, mock(), 50, 60, 10, 5, 300, 30000, 10000));
        context.refresh();
        records = context.getBean(ApprovalRecordRepository.class);
        String ddl = Files.readString(Path.of("sql/init-approval.sql"))
                .replace(" CHARACTER SET ascii COLLATE ascii_bin", "").replace(" CHARACTER SET ascii", "")
                .replace("payload JSON", "payload VARCHAR").replace(" STORED,", ",")
                .replace(" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4", "");
        for (String statement : ddl.substring(ddl.indexOf("CREATE TABLE")).split(";")) {
            if (!statement.isBlank()) jdbc.execute(statement);
        }
    }

    @AfterEach
    void close() {
        context.close();
        db.destroy();
    }

    private Operation start(String decision) {
        records.create(id, "key", request, 2001, 1, 3, submitted, decision,
                "REJECTED".equals(decision) ? "reason" : null,
                new AdjustmentDetails(1001, 101, "DAMAGE", 5, "damaged"));
        return records.claim(id, Claim.FIRST, 0).orElseThrow();
    }

    private int eventCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM kafka_outbox_events", Integer.class);
    }

    private void assertApproved() {
        assertEquals(1.0, approvedCount());
        var op = records.find(id).orElseThrow();
        assertEquals("COMPLETED", op.process());
        assertEquals("SUCCESS", op.task());
        assertEquals(1, eventCount());
        String eventId = jdbc.queryForObject("""
                SELECT event_id FROM kafka_outbox_events WHERE operation_id=? AND topic='approved'
                  AND message_key='1:101' AND status='PENDING'
                """, String.class, id.toString());
        var event = mapper.readTree(jdbc.queryForObject("SELECT payload FROM kafka_outbox_events", String.class));
        assertEquals(eventId, event.get("eventId").asString());
        assertEquals("ADJUSTMENT_APPROVED", event.get("eventType").asString());
        assertEquals(decided, Instant.parse(event.get("occurredAt").asString()));
        var data = event.get("data");
        assertEquals(id.toString(), data.get("operationId").asString());
        assertEquals(request.toString(), data.get("requestId").asString());
        assertEquals(5, data.get("quantity").asInt());
        assertEquals("damaged", data.get("description").asString());
        assertEquals("APPROVED", data.get("status").asString());
    }

    private double approvedCount() {
        return context.getBean(SimpleMeterRegistry.class).get("approval.approved").counter().count();
    }

    @Test
    void rolledBackApprovalIsNotCounted() {
        var op = start("APPROVED");
        var tx = new TransactionTemplate(context.getBean(DataSourceTransactionManager.class));
        tx.executeWithoutResult(status -> {
            assertTrue(records.finish(op, Outcome.SUCCESS, decided, null));
            assertEquals(0.0, approvedCount());
            status.setRollbackOnly();
        });
        verifyNoInteractions(delivery);
        assertEquals(0.0, approvedCount());
    }

    @Test
    void dispatchesOnlyTheInsertedEventAfterCommit() {
        var op = start("APPROVED");
        var tx = new TransactionTemplate(context.getBean(DataSourceTransactionManager.class));
        tx.executeWithoutResult(status -> {
            assertTrue(records.finish(op, Outcome.SUCCESS, decided, null));
            verifyNoInteractions(delivery);
        });
        String eventId = jdbc.queryForObject("SELECT event_id FROM kafka_outbox_events", String.class);
        verify(delivery, timeout(2000)).claim(eventId, 60);
    }

    @Test
    void confirmedApprovalEnqueuesOnlyOnce() {
        var op = start("APPROVED");
        assertEquals(0, eventCount());
        assertTrue(records.finish(op, Outcome.SUCCESS, decided, null));
        assertFalse(records.finish(op, Outcome.SUCCESS, decided, null));
        assertApproved();
    }

    @Test
    void reconciliationAfterLostResponseUsesStoredDetails() {
        var op = start("APPROVED");
        assertTrue(records.finish(op, Outcome.RETRY, null, "timeout"));
        assertEquals(0, eventCount());
        jdbc.update("UPDATE outbox_tasks SET next_retry_at=NOW(6)");
        SubmissionClient client = mock();
        when(client.inspect(null, request, id)).thenReturn(new SubmissionClient.DecisionResponse(
                request, 1L, "APPROVED", submitted, null, id, 2001L, decided, 3L, null, null, null, null, null));
        new AdjustmentApprovalService(null, client, records, mock(ServiceTokens.class)).check(id);
        assertApproved();
    }

    @Test
    void successfulDenialDoesNotEnqueue() {
        assertTrue(records.finish(start("REJECTED"), Outcome.SUCCESS, decided, null));
        assertEquals(0.0, approvedCount());
        assertEquals("COMPLETED", records.find(id).orElseThrow().process());
        assertEquals(0, eventCount());
    }

    @Test
    void insertFailureRollsBackBothUpdatesAndAllowsRecovery() {
        var op = start("APPROVED");
        jdbc.execute("ALTER TABLE kafka_outbox_events ADD CONSTRAINT reject_insert CHECK (topic <> 'approved')");
        assertThrows(DataIntegrityViolationException.class, () -> records.finish(op, Outcome.SUCCESS, decided, null));
        assertEquals(op, records.find(id).orElseThrow());
        assertEquals(0, eventCount());
        jdbc.execute("ALTER TABLE kafka_outbox_events DROP CONSTRAINT reject_insert");
        assertTrue(records.finish(op, Outcome.SUCCESS, decided, null));
        assertApproved();
    }

    @Test
    void incompleteLegacySnapshotCannotPublishInvalidData() {
        var op = start("APPROVED");
        jdbc.update("UPDATE approval_records SET quantity=NULL");
        assertThrows(EmptyResultDataAccessException.class, () -> records.finish(op, Outcome.SUCCESS, decided, null));
        assertEquals(op, records.find(id).orElseThrow());
        assertEquals(0, eventCount());
    }
}
