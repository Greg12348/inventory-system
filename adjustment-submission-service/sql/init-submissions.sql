USE submission;

CREATE TABLE IF NOT EXISTS adjustment_submissions (
    id CHAR(36) PRIMARY KEY,
    operation_id CHAR(36) NULL UNIQUE,
    manager_id BIGINT NULL,
    decided_at TIMESTAMP(6) NULL,
    approval_version BIGINT NOT NULL DEFAULT 0,
    employee_id BIGINT NOT NULL CHECK (employee_id > 0),
    store_id BIGINT NOT NULL CHECK (store_id > 0),
    product_id BIGINT NOT NULL CHECK (product_id > 0),
    request_type VARCHAR(16) NOT NULL,
    quantity INT NOT NULL CHECK (quantity > 0),
    description VARCHAR(500) NOT NULL,
    rejection_description VARCHAR(500) NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    -- NULL denotes a legacy submission without dynamic details.
    details_status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL DEFAULT NULL,
    submitted_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT chk_submission_details_status CHECK (
        details_status IS NULL OR details_status IN ('PENDING', 'READY', 'FAILED')
    ),
    INDEX idx_submission_status_time (status, submitted_at DESC, id DESC)
);

CREATE TABLE IF NOT EXISTS notifications (
    id CHAR(36) PRIMARY KEY,
    employee_id BIGINT NOT NULL,
    submission_id CHAR(36) NOT NULL,
    notification_type VARCHAR(16) NOT NULL,
    title VARCHAR(100) NOT NULL,
    message VARCHAR(1000) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    read_at TIMESTAMP(6) NULL DEFAULT NULL,
    CONSTRAINT uq_notification_submission UNIQUE (submission_id),
    CONSTRAINT fk_notification_submission FOREIGN KEY (submission_id) REFERENCES adjustment_submissions(id),
    CONSTRAINT chk_notification_type CHECK (notification_type IN ('APPROVED', 'REJECTED')),
    INDEX idx_notification_employee_time (employee_id, created_at DESC, id DESC),
    INDEX idx_notification_employee_read (employee_id, read_at)
);

CREATE TABLE IF NOT EXISTS submission_images (
    id CHAR(36) PRIMARY KEY,
    submission_id CHAR(36) NOT NULL,
    display_order TINYINT UNSIGNED NOT NULL,
    object_key VARBINARY(1024) NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    content_type VARCHAR(32) NOT NULL,
    file_size BIGINT NOT NULL,
    uploaded_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT uq_image_object_key UNIQUE (object_key),
    CONSTRAINT uq_image_position UNIQUE (submission_id, display_order),
    CONSTRAINT fk_image_submission FOREIGN KEY (submission_id) REFERENCES adjustment_submissions(id) ON DELETE CASCADE,
    CONSTRAINT chk_image_position CHECK (display_order BETWEEN 1 AND 5),
    CONSTRAINT chk_image_type CHECK (content_type IN ('image/jpeg', 'image/png')),
    CONSTRAINT chk_image_size CHECK (file_size BETWEEN 1 AND 5242880)
);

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
