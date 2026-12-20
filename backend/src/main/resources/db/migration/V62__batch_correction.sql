CREATE TABLE batch_correction (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    correction_no VARCHAR(40) NOT NULL UNIQUE,
    batch_id BIGINT NOT NULL,
    old_ext_batch_no VARCHAR(60),
    new_ext_batch_no VARCHAR(60),
    old_mfg_date DATE,
    new_mfg_date DATE,
    old_exp_date DATE,
    new_exp_date DATE,
    reason VARCHAR(500) NOT NULL,
    status VARCHAR(24) NOT NULL,
    requested_by VARCHAR(100) NOT NULL,
    requested_at DATETIME NOT NULL,
    decided_by VARCHAR(100),
    decided_at DATETIME,
    decision_note VARCHAR(500),
    open_key BIGINT UNIQUE,
    FOREIGN KEY (batch_id) REFERENCES batch(id),
    CHECK ((status = 'PENDING' AND open_key IS NOT NULL AND open_key = batch_id)
        OR (status IN ('CORRECTED','REJECTED','WITHDRAWN') AND open_key IS NULL))
);
CREATE INDEX idx_correction_batch ON batch_correction(batch_id, id);
CREATE INDEX idx_correction_status ON batch_correction(status, id);
