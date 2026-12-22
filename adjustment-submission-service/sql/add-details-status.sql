-- Existing submissions keep NULL. No backfill or MongoDB write is required.
USE submission;

SET @details_status_sql = (
    SELECT IF(COUNT(*) = 0,
        'ALTER TABLE adjustment_submissions
            ADD COLUMN details_status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL DEFAULT NULL AFTER status,
            ADD CONSTRAINT chk_submission_details_status CHECK (
                details_status IS NULL OR details_status IN (''PENDING'', ''READY'', ''FAILED'')
            )',
        'SELECT 1')
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'adjustment_submissions'
      AND column_name = 'details_status'
);
PREPARE details_status_statement FROM @details_status_sql;
EXECUTE details_status_statement;
DEALLOCATE PREPARE details_status_statement;
