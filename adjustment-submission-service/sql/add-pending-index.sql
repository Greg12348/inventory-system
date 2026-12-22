-- Run against existing databases. Re-running preserves the existing index.
USE submission;
SET @index_sql = (
    SELECT IF(COUNT(*) = 0,
        'CREATE INDEX idx_submission_status_time ON adjustment_submissions (status, submitted_at DESC, id DESC)',
        'SELECT 1')
    FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 'adjustment_submissions'
      AND index_name = 'idx_submission_status_time'
);
PREPARE index_statement FROM @index_sql;
EXECUTE index_statement;
DEALLOCATE PREPARE index_statement;
