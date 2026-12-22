package com.libo.inventory.approval.kafka.outbox;

import com.libo.inventory.approval.client.SubmissionClient;
import com.libo.inventory.approval.client.SubmissionClient.DecisionResponse;
import com.libo.inventory.approval.kafka.publisher.AdjustmentApprovedPublisher;
import com.libo.inventory.approval.repository.ApprovalRecordRepository;
import com.libo.inventory.approval.security.SubmissionTokenExchange;
import com.libo.inventory.approval.service.AdjustmentApprovalService;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ApprovalDeliveryIT {
    private static final String TOPIC = "inventory.adjustment.approved";
    private static final String BROKER = "127.0.0.1:29379";
    private static final Instant TIME = Instant.parse("2026-12-12T10:00:00Z");
    private static final String ID = "11111111-2222-3333-4444-555555555555";
    private final Jwt manager = Jwt.withTokenValue("test").header("alg", "none")
            .subject("2001").claim("storeIds", List.of(1)).build();

    @Configuration
    @EnableAutoConfiguration
    @Import({ApprovalRecordRepository.class, KafkaOutboxRepository.class,
            AdjustmentApprovedPublisher.class, KafkaOutboxScheduler.class})
    static class Config {}

    @Configuration
    @EnableScheduling
    static class ScheduledDelivery {}

    @Test
    void deliver() throws Exception {
        String phase = System.getProperty("it.phase");
        assertTrue(Set.of("offline", "online", "duplicate").contains(phase));
        var app = new SpringApplicationBuilder(Config.class).web(WebApplicationType.NONE);
        if ("online".equals(phase)) app.sources(ScheduledDelivery.class);
        try (var context = app.run(
                "--spring.datasource.url=jdbc:mysql://127.0.0.1:23379/approval?sslMode=DISABLED&allowPublicKeyRetrieval=true&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
                "--spring.datasource.username=integration",
                "--spring.datasource.password=" + Objects.requireNonNull(System.getenv("IT_DB_PASSWORD")),
                "--spring.kafka.bootstrap-servers=" + BROKER,
                // This isolated fixture uses a disposable plaintext broker on port 29379.
                "--spring.kafka.security.protocol=PLAINTEXT",
                "--spring.kafka.admin.auto-create=false",
                "--approval.kafka.outbox.enabled=true",
                // This fixture claims leases and triggers delivery manually before testing polling.
                "--kafka.outbox.immediate-enabled=false",
                "--logging.level.root=WARN")) {
            var jdbc = context.getBean(JdbcTemplate.class);
            if ("offline".equals(phase)) {
                new ResourceDatabasePopulator(new FileSystemResource("sql/init-approval.sql"))
                        .execute(Objects.requireNonNull(jdbc.getDataSource()));
                var service = service(context.getBean(ApprovalRecordRepository.class));
                UUID request = UUID.fromString(ID);
                var approved = service.submit(manager, request, "approve", true, null);
                assertEquals("APPROVED", approved.status());
                assertEquals(approved.operationId(), service.submit(manager, request, "approve", true, null).operationId());
                assertEquals("REJECTED", service.submit(manager, UUID.randomUUID(), "deny", false, "reason").status());
                assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM kafka_outbox_events", Integer.class));
                context.getBean(KafkaOutboxScheduler.class).dispatch();
                assertEquals("PENDING", jdbc.queryForObject("""
                        SELECT status FROM kafka_outbox_events WHERE retry_count=1 AND next_retry_at IS NOT NULL
                        AND last_error IS NOT NULL AND locked_by IS NULL
                        """, String.class));
                System.out.println("IT offline: approval, replay, denial and retry verified");
                var second = service.submit(manager, UUID.randomUUID(), "lease", true, null);
                String id = jdbc.queryForObject("SELECT event_id FROM kafka_outbox_events WHERE operation_id=?",
                        String.class, second.operationId().toString());
                assertTrue(context.getBean(KafkaOutboxRepository.class).claim(id, 2).isPresent());
                jdbc.execute("ALTER TABLE kafka_outbox_events ADD CONSTRAINT reject_insert CHECK (message_key <> '1:102')");
                var failed = service.submit(manager, new UUID(0, 1), "rollback", true, null);
                assertEquals("PROCESSING", failed.processStatus());
                assertEquals(1, jdbc.queryForObject("""
                        SELECT COUNT(*) FROM approval_records r JOIN outbox_tasks t USING(operation_id)
                        WHERE r.operation_id=? AND r.process_status='PROCESSING' AND t.task_status='EXECUTING'
                        AND r.decided_at IS NULL
                        """, Integer.class, failed.operationId().toString()));
                assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM kafka_outbox_events", Integer.class));
                jdbc.execute("ALTER TABLE kafka_outbox_events DROP CHECK reject_insert");
                System.out.println("IT offline: interrupted lease and MySQL rollback verified");
            } else if ("duplicate".equals(phase)) {
                var op = service(context.getBean(ApprovalRecordRepository.class))
                        .submit(manager, UUID.randomUUID(), "duplicate", true, null);
                String id = jdbc.queryForObject("SELECT event_id FROM kafka_outbox_events WHERE operation_id=?",
                        String.class, op.operationId().toString());
                var event = context.getBean(KafkaOutboxRepository.class).claim(id, 5).orElseThrow();
                var ack = context.getBean(AdjustmentApprovedPublisher.class).publish(event)
                        .get(40, java.util.concurrent.TimeUnit.SECONDS).getRecordMetadata();
                // Drop the ACK before markSent, just as a process crash would.
                Thread.sleep(5100);
                context.getBean(KafkaOutboxScheduler.class).dispatch();
                assertEquals("SENT", jdbc.queryForObject(
                        "SELECT status FROM kafka_outbox_events WHERE event_id=? AND version=2", String.class, id));
                try (var consumer = new KafkaConsumer<String, String>(Map.of("bootstrap.servers", BROKER,
                        "enable.auto.commit", false), new StringDeserializer(), new StringDeserializer())) {
                    var partition = new TopicPartition(TOPIC, ack.partition());
                    consumer.assign(List.of(partition));
                    consumer.seek(partition, ack.offset());
                    var offsets = new ArrayList<Long>();
                    long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
                    while (offsets.size() < 2 && System.nanoTime() < deadline) {
                        for (var record : consumer.poll(Duration.ofSeconds(1))) {
                            assertEquals(event.payload(), record.value());
                            assertEquals(event.messageKey(), record.key());
                            offsets.add(record.offset());
                        }
                    }
                    assertEquals(List.of(ack.offset(), ack.offset() + 1), offsets);
                    System.out.printf("IT duplicate event=%s offsets=%s%n", id, offsets);
                }
            } else {
                var live = service(context.getBean(ApprovalRecordRepository.class))
                        .submit(manager, UUID.randomUUID(), "live", true, null);
                assertEquals("APPROVED", live.status());
                verifyDelivery(jdbc, context.getBean(ObjectMapper.class));
            }
        }
    }

    private AdjustmentApprovalService service(ApprovalRecordRepository records) {
        SubmissionClient client = mock();
        when(client.snapshot(isNull(), any())).thenAnswer(call -> new DecisionResponse(
                call.getArgument(1), 1L, "PENDING", TIME, null, null, null, null, 3L,
                1001L, new UUID(0, 1).equals(call.getArgument(1)) ? 102L : 101L, "DAMAGE", 5, "包装破损"));
        when(client.decide(isNull(), any(), any(), anyLong(), any())).thenAnswer(call -> {
            String reason = call.getArgument(4);
            return new DecisionResponse(call.getArgument(1), 1L, reason == null ? "APPROVED" : "REJECTED",
                    TIME, reason, call.getArgument(2), 2001L, TIME.plusSeconds(45), 3L, null, null, null, null, null);
        });
        return new AdjustmentApprovalService(mock(SubmissionTokenExchange.class), client, records, null);
    }

    private void verifyDelivery(JdbcTemplate jdbc, ObjectMapper mapper) throws Exception {
        var expected = new HashSet<>(jdbc.queryForList("SELECT event_id FROM kafka_outbox_events", String.class));
        assertEquals(3, expected.size());
        try (var consumer = new KafkaConsumer<String, String>(Map.of("bootstrap.servers", BROKER,
                "enable.auto.commit", false, "auto.offset.reset", "earliest"),
                new StringDeserializer(), new StringDeserializer())) {
            var partitions = consumer.partitionsFor(TOPIC, Duration.ofSeconds(20)).stream()
                    .map(p -> new TopicPartition(TOPIC, p.partition())).toList();
            assertEquals(3, partitions.size());
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            long deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
            while (!expected.isEmpty() && System.nanoTime() < deadline) {
                for (var record : consumer.poll(Duration.ofSeconds(1))) {
                    assertEquals("1:101", record.key());
                    var event = mapper.readTree(record.value());
                    String id = event.get("eventId").asString();
                    assertTrue(expected.remove(id));
                    assertEquals("ADJUSTMENT_APPROVED", event.get("eventType").asString());
                    assertEquals(2, event.get("eventVersion").asInt());
                    assertEquals(TIME.plusSeconds(45), Instant.parse(event.get("occurredAt").asString()));
                    var data = event.get("data");
                    assertEquals("APPROVED", data.get("status").asString());
                    assertEquals("包装破损", data.get("description").asString());
                    assertFalse(data.has("requestType"));
                    assertEquals(5, data.get("quantity").asInt());
                    assertEquals(3, data.get("approvalVersion").asInt());
                    assertEquals(2001, data.get("managerId").asInt());
                    assertEquals(1001, data.get("employeeId").asInt());
                    assertEquals(101, data.get("productId").asInt());
                    assertEquals(1, data.get("storeId").asInt());
                    assertEquals(TIME, Instant.parse(data.get("submittedAt").asString()));
                    assertEquals(TIME.plusSeconds(45), Instant.parse(data.get("decidedAt").asString()));
                    assertEquals(1, jdbc.queryForObject("""
                            SELECT COUNT(*) FROM kafka_outbox_events e JOIN approval_records r USING(operation_id)
                            WHERE e.event_id=? AND r.request_id=? AND e.operation_id=?
                            """, Integer.class, id, data.get("requestId").asString(), data.get("operationId").asString()));
                    System.out.printf("IT delivered %s key=%s partition=%d offset=%d%n",
                            id, record.key(), record.partition(), record.offset());
                }
            }
            assertTrue(expected.isEmpty());
            assertEquals(3, consumer.endOffsets(partitions).values().stream().mapToLong(Long::longValue).sum());
            while (System.nanoTime() < deadline && jdbc.queryForObject(
                    "SELECT COUNT(*) FROM kafka_outbox_events WHERE status='SENT'", Integer.class) < 3) {
                Thread.sleep(100);
            }
            assertEquals(3, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM kafka_outbox_events WHERE status='SENT' AND published_at IS NOT NULL
                    AND locked_by IS NULL AND next_retry_at IS NULL AND last_error IS NULL
                    """, Integer.class));
        }
    }
}
