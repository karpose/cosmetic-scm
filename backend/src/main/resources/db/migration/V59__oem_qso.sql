CREATE TABLE oem_qso (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    partner_id BIGINT NOT NULL,
    name VARCHAR(64) NOT NULL,
    effective_from DATE NOT NULL,
    effective_to DATE,
    note VARCHAR(300),
    created_by VARCHAR(64) NOT NULL,
    created_at DATETIME NOT NULL,
    voided BOOLEAN NOT NULL DEFAULT FALSE,
    void_reason VARCHAR(300),
    voided_by VARCHAR(64),
    voided_at DATETIME,
    FOREIGN KEY (partner_id) REFERENCES partner(id)
);
CREATE INDEX idx_oem_qso_term ON oem_qso(partner_id, voided, effective_from);

ALTER TABLE oem_report ADD COLUMN qso_reviewed BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE oem_report ADD COLUMN qso_reviewer VARCHAR(64);
ALTER TABLE oem_report ADD COLUMN qso_reviewed_date DATE;
