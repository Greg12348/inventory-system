USE submission;
ALTER TABLE adjustment_submissions
    ADD COLUMN operation_id CHAR(36) NULL UNIQUE,
    ADD COLUMN manager_id BIGINT NULL,
    ADD COLUMN decided_at TIMESTAMP(6) NULL,
    ADD COLUMN approval_version BIGINT NOT NULL DEFAULT 0;

-- Existing terminal rows have no verified operation identity. Never replay them.
SELECT id, store_id, status FROM adjustment_submissions
WHERE status IN ('APPROVED','REJECTED') AND operation_id IS NULL;
