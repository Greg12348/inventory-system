USE aggregation;

CREATE TABLE IF NOT EXISTS aggregation_batches (
    batch_id CHAR(36) PRIMARY KEY,
    business_date DATE NOT NULL UNIQUE,
    cutoff_at TIMESTAMP(6) NOT NULL,
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PROCESSING',
    record_count BIGINT UNSIGNED NOT NULL DEFAULT 0,
    started_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    finished_at TIMESTAMP(6) NULL,
    last_error VARCHAR(500) NULL,
    CONSTRAINT chk_batch_status CHECK (status IN ('PROCESSING','COMPLETED','FAILED')),
    CONSTRAINT chk_batch_finish CHECK ((status = 'PROCESSING') = (finished_at IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- One committed row per approved adjustment. A rollback must also undo its deduplication key.
CREATE TABLE IF NOT EXISTS approved_adjustments (
    event_id CHAR(36) PRIMARY KEY,
    event_version INT NOT NULL,
    CONSTRAINT chk_approved_event_version CHECK (event_version IN (1, 2)),
    request_id CHAR(36) NOT NULL,
    operation_id CHAR(36) NOT NULL,
    approval_version BIGINT NOT NULL CHECK (approval_version >= 0),
    employee_id BIGINT NOT NULL CHECK (employee_id > 0),
    manager_id BIGINT NOT NULL CHECK (manager_id > 0),
    store_id BIGINT NOT NULL CHECK (store_id > 0),
    product_id BIGINT NOT NULL CHECK (product_id > 0),
    quantity INT NOT NULL CHECK (quantity > 0),
    description VARCHAR(500) NOT NULL CHECK (CHAR_LENGTH(TRIM(description)) > 0),
    submitted_at TIMESTAMP(6) NOT NULL,
    decided_at TIMESTAMP(6) NOT NULL,
    processed_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY uq_approved_operation (operation_id),
    UNIQUE KEY uq_approved_request (request_id),
    batch_id CHAR(36) NULL,
    CONSTRAINT fk_adjustment_batch FOREIGN KEY (batch_id) REFERENCES aggregation_batches(batch_id),
    INDEX idx_unbatched (batch_id, processed_at),
    INDEX idx_batch_product (batch_id, store_id, product_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS kafka_outbox_events (
    event_id CHAR(36) PRIMARY KEY,
    batch_id CHAR(36) NOT NULL,
    store_id BIGINT NOT NULL CHECK (store_id > 0),
    product_id BIGINT NOT NULL CHECK (product_id > 0),
    total_quantity BIGINT NOT NULL CHECK (total_quantity > 0),
    adjustment_count BIGINT NOT NULL CHECK (adjustment_count > 0),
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
    UNIQUE KEY uq_batch_product (batch_id, store_id, product_id),
    CONSTRAINT fk_event_batch FOREIGN KEY (batch_id) REFERENCES aggregation_batches(batch_id),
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
