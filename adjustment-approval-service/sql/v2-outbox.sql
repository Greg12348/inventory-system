USE approval;
-- Apply once to v1 with writers stopped. Existing final decisions retain their IDs and dates.
ALTER TABLE approval_records
    DROP INDEX uq_approval_request,
    MODIFY decided_at TIMESTAMP(6) NULL,
    ADD operation_id CHAR(36) NULL UNIQUE,
    ADD client_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD approval_version BIGINT NULL,
    ADD submitted_at TIMESTAMP(6) NULL,
    ADD process_status VARCHAR(20) NOT NULL DEFAULT 'COMPLETED',
    ADD created_at TIMESTAMP(6) NULL,
    ADD updated_at TIMESTAMP(6) NULL ON UPDATE CURRENT_TIMESTAMP(6),
    ADD active_request_id CHAR(36) GENERATED ALWAYS AS
        (CASE WHEN process_status <> 'FAILED' THEN request_id END) STORED,
    ADD UNIQUE KEY uq_active_request (active_request_id),
    ADD UNIQUE KEY uq_manager_key (manager_id, client_key),
    ADD CONSTRAINT chk_process CHECK (process_status IN ('PROCESSING','COMPLETED','FAILED','MANUAL_REVIEW')),
    ADD CONSTRAINT chk_operation CHECK (operation_id IS NULL OR
        (client_key IS NOT NULL AND approval_version IS NOT NULL AND submitted_at IS NOT NULL));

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

SELECT id, request_id, store_id, decision, decided_at FROM approval_records WHERE operation_id IS NULL;
