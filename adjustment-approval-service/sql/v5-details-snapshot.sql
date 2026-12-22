USE approval;

-- Apply after v4-kafka-outbox.sql. Never reconstruct historical snapshots from current data.
SET @details_snapshot_sql = (
    SELECT IF(COUNT(*) = 0,
        'ALTER TABLE approval_records ADD COLUMN details_snapshot JSON NULL AFTER description',
        'SELECT 1')
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'approval_records'
      AND column_name = 'details_snapshot'
);
PREPARE details_snapshot_statement FROM @details_snapshot_sql;
EXECUTE details_snapshot_statement;
DEALLOCATE PREPARE details_snapshot_statement;
