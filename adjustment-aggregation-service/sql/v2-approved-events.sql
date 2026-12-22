USE aggregation;

-- Upgrade the original MySQL 8 schema before deploying the V2 consumer.
-- MySQL generated the name of the original inline event_version CHECK.
SET @v1_check = (
    SELECT tc.CONSTRAINT_NAME
    FROM information_schema.TABLE_CONSTRAINTS tc
    JOIN information_schema.CHECK_CONSTRAINTS cc
      ON cc.CONSTRAINT_SCHEMA = tc.CONSTRAINT_SCHEMA AND cc.CONSTRAINT_NAME = tc.CONSTRAINT_NAME
    WHERE tc.TABLE_SCHEMA = DATABASE() AND tc.TABLE_NAME = 'approved_adjustments'
      AND tc.CONSTRAINT_TYPE = 'CHECK'
      AND REGEXP_REPLACE(cc.CHECK_CLAUSE, '[`()[:space:]]', '') = 'event_version=1'
);

-- Keep historical request_type values. New inserts omit this legacy column.
SET @upgrade = IF(@v1_check IS NULL, 'SELECT 1',
    CONCAT('ALTER TABLE approved_adjustments DROP CHECK `', REPLACE(@v1_check, '`', '``'), '`, ',
           'ADD CONSTRAINT chk_approved_event_version CHECK (event_version IN (1, 2)), ',
           'DROP CHECK chk_approved_type, ',
           'MODIFY COLUMN request_type VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL'));
PREPARE upgrade_approved_events FROM @upgrade;
EXECUTE upgrade_approved_events;
DEALLOCATE PREPARE upgrade_approved_events;
