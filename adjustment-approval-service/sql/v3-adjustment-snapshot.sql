USE approval;

-- Apply once after v2-outbox.sql. Historical snapshots are unknown.
ALTER TABLE approval_records
    ADD COLUMN employee_id BIGINT NULL CHECK (employee_id > 0),
    ADD COLUMN product_id BIGINT NULL CHECK (product_id > 0),
    ADD COLUMN request_type VARCHAR(16) NULL,
    ADD COLUMN quantity INT NULL CHECK (quantity > 0),
    ADD COLUMN description VARCHAR(500) NULL;
