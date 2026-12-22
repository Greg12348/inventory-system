USE approval;
-- Apply after v3-adjustment-snapshot.sql. Do not replay historical decisions.
CREATE TABLE IF NOT EXISTS kafka_outbox_events (
    event_id CHAR(36) PRIMARY KEY,
    operation_id CHAR(36) NOT NULL,
    topic VARCHAR(249) CHARACTER SET ascii NOT NULL,
    message_key VARCHAR(64) NOT NULL,
    payload JSON NOT NULL,
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PENDING',
    retry_count INT UNSIGNED NOT NULL DEFAULT 0,
    next_retry_at TIMESTAMP(6) NULL DEFAULT CURRENT_TIMESTAMP(6),
    last_error VARCHAR(500) NULL,
    locked_by CHAR(36) NULL,
    locked_until TIMESTAMP(6) NULL,
    version BIGINT UNSIGNED NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    published_at TIMESTAMP(6) NULL,
    UNIQUE KEY uq_kafka_operation (operation_id),
    CONSTRAINT fk_kafka_operation FOREIGN KEY (operation_id) REFERENCES approval_records(operation_id),
    CONSTRAINT chk_kafka_status CHECK (status IN ('PENDING','SENDING','SENT','FAILED')),
    CONSTRAINT chk_kafka_schedule CHECK ((status = 'PENDING') = (next_retry_at IS NOT NULL)),
    CONSTRAINT chk_kafka_lease CHECK (
        (status = 'SENDING' AND locked_by IS NOT NULL AND locked_until IS NOT NULL) OR
        (status <> 'SENDING' AND locked_by IS NULL AND locked_until IS NULL)
    ),
    CONSTRAINT chk_kafka_published CHECK ((status = 'SENT') = (published_at IS NOT NULL)),
    INDEX idx_kafka_due (status, next_retry_at),
    INDEX idx_kafka_expired (status, locked_until)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
