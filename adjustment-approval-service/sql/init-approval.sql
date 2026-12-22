USE approval;

-- One final decision per request. Submission owns the referenced request.
CREATE TABLE IF NOT EXISTS approval_records (
    id CHAR(36) PRIMARY KEY,
    request_id CHAR(36) NOT NULL,
    manager_id BIGINT NOT NULL CHECK (manager_id > 0),
    store_id BIGINT NOT NULL CHECK (store_id > 0),
    employee_id BIGINT NULL CHECK (employee_id > 0),
    product_id BIGINT NULL CHECK (product_id > 0),
    request_type VARCHAR(16) NULL,
    quantity INT NULL CHECK (quantity > 0),
    description VARCHAR(500) NULL,
    -- Template versions and dynamic fields at approval time. NULL for legacy submissions.
    details_snapshot JSON NULL,
    decision VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    reason VARCHAR(500) NULL,
    decided_at TIMESTAMP(6) NULL,
    operation_id CHAR(36) NULL UNIQUE,
    client_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    approval_version BIGINT NULL,
    submitted_at TIMESTAMP(6) NULL,
    process_status VARCHAR(20) NOT NULL DEFAULT 'COMPLETED',
    created_at TIMESTAMP(6) NULL,
    updated_at TIMESTAMP(6) NULL ON UPDATE CURRENT_TIMESTAMP(6),
    active_request_id CHAR(36) GENERATED ALWAYS AS
        (CASE WHEN process_status <> 'FAILED' THEN request_id END) STORED,
    UNIQUE KEY uq_active_request (active_request_id),
    UNIQUE KEY uq_manager_key (manager_id, client_key),
    CONSTRAINT chk_process CHECK (process_status IN ('PROCESSING','COMPLETED','FAILED','MANUAL_REVIEW')),
    CONSTRAINT chk_operation CHECK (operation_id IS NULL OR
        (client_key IS NOT NULL AND approval_version IS NOT NULL AND submitted_at IS NOT NULL)),
    CONSTRAINT chk_approval_decision CHECK (decision IN ('APPROVED', 'REJECTED')),
    CONSTRAINT chk_approval_reason CHECK (
        decision <> 'REJECTED' OR (reason IS NOT NULL AND CHAR_LENGTH(TRIM(reason)) > 0)
    ),
    INDEX idx_approval_store_time (store_id, decided_at DESC, id DESC),
    INDEX idx_approval_manager_time (manager_id, decided_at DESC, id DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS outbox_tasks (
    operation_id CHAR(36) PRIMARY KEY,
    task_status VARCHAR(20) NOT NULL,
    retry_count INT NOT NULL DEFAULT 0,
    next_retry_at TIMESTAMP(6) NULL,
    last_error VARCHAR(80) NULL,
    locked_by CHAR(36) NULL,
    locked_until TIMESTAMP(6) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    invalidating BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    finished_at TIMESTAMP(6) NULL,
    CONSTRAINT fk_outbox_record FOREIGN KEY (operation_id) REFERENCES approval_records(operation_id),
    CONSTRAINT chk_task CHECK (task_status IN
        ('PENDING','EXECUTING','RETRY','WAITING_AUTH','SUCCESS','FAILED','MANUAL_REVIEW')),
    INDEX idx_due (task_status, next_retry_at),
    INDEX idx_expired (task_status, locked_until),
    INDEX idx_finished (task_status, finished_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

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
