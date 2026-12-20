-- 受托厂申报没有声明负责人审核的（不用门户、V59 之前的申报），由质量部门按受托厂的纸质审核记录登记。
-- dup_key 在有效时等于 batch_id，作废后置空：同一批次只能有一条有效登记。
CREATE TABLE oem_qso_offline (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    batch_id      BIGINT       NOT NULL,
    mo_id         BIGINT       NOT NULL,
    reviewer      VARCHAR(64)  NOT NULL,
    reviewed_date DATE         NOT NULL,
    evidence      VARCHAR(300) NOT NULL,
    created_by    VARCHAR(64)  NOT NULL,
    created_at    DATETIME     NOT NULL,
    voided        BOOLEAN      NOT NULL DEFAULT FALSE,
    void_reason   VARCHAR(300),
    voided_by     VARCHAR(64),
    voided_at     DATETIME,
    dup_key       BIGINT,
    CONSTRAINT uk_oem_qso_offline_dup UNIQUE (dup_key),
    CONSTRAINT fk_oem_qso_offline_batch FOREIGN KEY (batch_id) REFERENCES batch (id),
    CONSTRAINT fk_oem_qso_offline_mo FOREIGN KEY (mo_id) REFERENCES mfg_order (id)
);
CREATE INDEX idx_oem_qso_offline_batch ON oem_qso_offline (batch_id, voided);

-- 上市放行时受托厂负责人审核的核对结果（OemQsoRule.Status），自产和期初为空。
-- 这一列以前的放行没有记录，GMP 自查第 13 项按“系统记录前放行”提示人工核对，不判为问题。
ALTER TABLE quality_decision ADD COLUMN oem_qso_status VARCHAR(16);
