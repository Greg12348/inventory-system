USE submission;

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
