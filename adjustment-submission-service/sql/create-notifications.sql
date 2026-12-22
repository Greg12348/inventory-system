USE submission;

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
