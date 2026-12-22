USE submission;
SET @column_sql = (
    SELECT IF(COUNT(*) = 0,
        'ALTER TABLE adjustment_submissions ADD COLUMN rejection_description VARCHAR(500) NULL',
        'SELECT 1')
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'adjustment_submissions'
      AND column_name = 'rejection_description'
);
PREPARE column_statement FROM @column_sql;
EXECUTE column_statement;
DEALLOCATE PREPARE column_statement;
