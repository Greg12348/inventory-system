package com.libo.inventory.common.kafka.outbox;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** MySQL delivery state shared by services with a local kafka_outbox_events table. */
public abstract class JdbcKafkaOutbox {
    private static final String DUE = """
            ((status='PENDING' AND next_retry_at <= CURRENT_TIMESTAMP(6))
             OR (status='SENDING' AND locked_until <= CURRENT_TIMESTAMP(6)))
            """;
    private static final String OWNED = """
             WHERE event_id=? AND status='SENDING' AND locked_by=? AND version=?
               AND locked_until > CURRENT_TIMESTAMP(6)
            """;
    protected final JdbcTemplate jdbc;
    private final String owner = UUID.randomUUID().toString();

    protected JdbcKafkaOutbox(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<String> due(int limit) {
        return jdbc.queryForList("SELECT event_id FROM kafka_outbox_events WHERE " + DUE
                + " ORDER BY COALESCE(next_retry_at, locked_until), event_id LIMIT ?", String.class, limit);
    }

    @Transactional
    public Optional<KafkaOutboxEvent> claim(String id, int leaseSeconds) {
        int changed = jdbc.update("""
                UPDATE kafka_outbox_events SET status='SENDING', next_retry_at=NULL,
                    locked_by=?, locked_until=TIMESTAMPADD(SECOND, ?, CURRENT_TIMESTAMP(6)), version=version+1
                WHERE event_id=? AND
                """ + DUE, owner, leaseSeconds, id);
        if (changed == 0) {
            return Optional.empty();
        }
        return Optional.ofNullable(jdbc.queryForObject("""
                SELECT topic, message_key, payload, retry_count, version
                FROM kafka_outbox_events WHERE event_id=?
                """, (rs, n) -> new KafkaOutboxEvent(UUID.fromString(id), rs.getString("topic"),
                rs.getString("message_key"), rs.getString("payload"), rs.getInt("retry_count"),
                rs.getLong("version"), owner), id));
    }

    public boolean markSent(KafkaOutboxEvent e) {
        return jdbc.update("""
                UPDATE kafka_outbox_events SET status='SENT', published_at=CURRENT_TIMESTAMP(6),
                    locked_by=NULL, locked_until=NULL, last_error=NULL
                """ + OWNED, e.eventId().toString(), e.owner(), e.version()) == 1;
    }

    public boolean markFailure(KafkaOutboxEvent e, String error, Integer retrySeconds) {
        boolean retry = retrySeconds != null;
        return jdbc.update("""
                UPDATE kafka_outbox_events SET status=?, last_error=?, locked_by=NULL, locked_until=NULL,
                    retry_count=retry_count+?, next_retry_at=TIMESTAMPADD(SECOND, ?, CURRENT_TIMESTAMP(6))
                """ + OWNED, retry ? "PENDING" : "FAILED", error, retry ? 1 : 0, retrySeconds,
                e.eventId().toString(), e.owner(), e.version()) == 1;
    }
}
