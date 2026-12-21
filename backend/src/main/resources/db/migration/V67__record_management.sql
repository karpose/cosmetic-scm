CREATE TABLE access_review (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    record_date DATE NOT NULL,
    reviewer VARCHAR(64) NOT NULL,
    created_at DATETIME NOT NULL,
    review_scope VARCHAR(500) NOT NULL,
    account_count INT NOT NULL,
    account_snapshot LONGTEXT NOT NULL,
    issues_found BOOLEAN NOT NULL,
    findings VARCHAR(2000),
    resolution VARCHAR(2000) NOT NULL,
    void_reason VARCHAR(500),
    voided_by VARCHAR(64),
    voided_at DATETIME
);
CREATE INDEX ix_review_date ON access_review(record_date, id);

CREATE TABLE backup_drill (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    record_date DATE NOT NULL,
    reviewer VARCHAR(64) NOT NULL,
    created_at DATETIME NOT NULL,
    backup_ref VARCHAR(255) NOT NULL,
    restore_env VARCHAR(255) NOT NULL,
    checks_done VARCHAR(2000) NOT NULL,
    successful BOOLEAN NOT NULL,
    duration_minutes INT,
    performed_by VARCHAR(64) NOT NULL,
    void_reason VARCHAR(500),
    voided_by VARCHAR(64),
    voided_at DATETIME
);
CREATE INDEX ix_drill_date ON backup_drill(record_date, id);
CREATE INDEX ix_drill_success ON backup_drill(successful, record_date);
