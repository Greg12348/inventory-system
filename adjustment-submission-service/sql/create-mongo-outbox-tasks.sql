USE submission;
-- Apply after add-details-status.sql on existing databases.

-- One durable write per dynamic submission. Legacy submissions have no task.
CREATE TABLE IF NOT EXISTS mongo_outbox_tasks (
    request_id CHAR(36) PRIMARY KEY,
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
    CONSTRAINT fk_mongo_outbox_request FOREIGN KEY (request_id) REFERENCES adjustment_submissions(id),
    CONSTRAINT chk_mongo_outbox_status CHECK (status IN ('PENDING','EXECUTING','RETRY','SUCCESS','FAILED')),
    CONSTRAINT chk_mongo_outbox_schedule CHECK (
        (status IN ('PENDING','RETRY')) = (next_retry_at IS NOT NULL)
    ),
    CONSTRAINT chk_mongo_outbox_lease CHECK (
        (status = 'EXECUTING' AND locked_by IS NOT NULL AND locked_until IS NOT NULL) OR
        (status <> 'EXECUTING' AND locked_by IS NULL AND locked_until IS NULL)
    ),
    INDEX idx_mongo_outbox_due (status, next_retry_at),
    INDEX idx_mongo_outbox_expired (status, locked_until)
) ENGINE=InnoDB;
