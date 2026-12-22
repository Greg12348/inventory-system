package com.libo.inventory.approval;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Duration;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Case 04. Run only against a disposable stack, including Kafka. The fixture
 * produces a real approval event. Supply employee and manager JWTs for store 1.
 * Set approval.outbox.interval-ms=1000 and keep the Submission MySQL lock
 * timeout longer than the HTTP timeout plus the first reconciliation delay.
 */
@EnabledIfEnvironmentVariable(named = "E2E_ISOLATED_STACK", matches = "true")
class InFlightApprovalIT {
    @Test
    void lateCommitIsReconciledWithoutResendingApproval() throws Exception {
        var approval = new JdbcTemplate(database("APPROVAL"));
        var source = database("SUBMISSION");
        var submission = new JdbcTemplate(source);
        var manager = env("E2E_MANAGER_TOKEN");
        var approvalUrl = env("E2E_APPROVAL_URL");
        String request = given().baseUri(env("E2E_SUBMISSION_URL"))
                .auth().oauth2(env("E2E_EMPLOYEE_TOKEN"))
                .contentType("application/json")
                .body("""
                        {"storeId":1,"productId":101,"requestType":"DAMAGE",
                         "quantity":1,"description":"Case 04 in-flight approval"}
                        """)
                .post("/api/adjustment-requests")
                .then().statusCode(201).extract().path("requestId");
        assertNotNull(request);

        String operation;
        // Snapshot and inspect are ordinary reads. Only the decision's
        // SELECT FOR UPDATE waits for this connection to release the row.
        try (var lock = source.getConnection()) {
            lock.setAutoCommit(false);
            try (var statement = lock.prepareStatement(
                    "SELECT status FROM adjustment_submissions WHERE id=? FOR UPDATE")) {
                statement.setString(1, request);
                try (var row = statement.executeQuery()) {
                    assertTrue(row.next());
                    assertEquals("PENDING", row.getString(1));
                }
                var response = given().baseUri(approvalUrl).auth().oauth2(manager)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .post("/api/approvals/{id}/approve", request)
                        .then().statusCode(202).extract();
                operation = response.path("operationId");
                assertNotNull(operation);
                assertEquals("RETRY", response.<String>path("taskStatus"));
                await().atMost(Duration.ofSeconds(45)).untilAsserted(() ->
                        assertEquals("PROCESSING/WAITING_AUTH", state(approval, operation)));
                assertEquals(0, notifications(submission, request));
            } finally {
                lock.rollback();
            }
        }

        // No resume or second POST. The original Submission transaction must finish.
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertEquals("APPROVED/" + operation, submission.queryForObject("""
                        SELECT CONCAT(status, '/', operation_id) FROM adjustment_submissions
                        WHERE id=?
                        """, String.class, request)));
        // WAITING_AUTH is eligible for the next automatic check after 300 seconds.
        await().pollInterval(Duration.ofSeconds(2)).atMost(Duration.ofMinutes(6))
                .untilAsserted(() -> assertEquals("COMPLETED/SUCCESS", state(approval, operation)));
        assertEquals(1, notifications(submission, request));
        assertEquals(1, approval.queryForObject(
                "SELECT COUNT(*) FROM approval_records WHERE request_id=?", Integer.class, request));
        assertEquals(1, approval.queryForObject(
                "SELECT COUNT(*) FROM kafka_outbox_events WHERE operation_id=?", Integer.class, operation));
    }

    private static String state(JdbcTemplate db, String operation) {
        return db.queryForObject("""
                SELECT CONCAT(r.process_status, '/', t.task_status)
                FROM approval_records r JOIN outbox_tasks t USING (operation_id)
                WHERE r.operation_id=?
                """, String.class, operation);
    }

    private static int notifications(JdbcTemplate db, String request) {
        return db.queryForObject("SELECT COUNT(*) FROM notifications WHERE submission_id=?",
                Integer.class, request);
    }

    private static DriverManagerDataSource database(String service) {
        String prefix = "E2E_" + service + "_DB_";
        return new DriverManagerDataSource(env(prefix + "URL"), env(prefix + "USER"), env(prefix + "PASSWORD"));
    }

    private static String env(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing " + name);
        return value;
    }
}
