-- 不合格成品的处理：退回受托厂、返工、受托厂扣款。语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
-- 退回受托厂后怎么处理：DESTROY 受托厂销毁（要有销毁证明）、OTHER 其他处理。退给供应商的物料为空
ALTER TABLE supplier_return ADD COLUMN handling VARCHAR(12);

-- 返工单：来源是一个判了不合格的成品批次，只能由原来的受托厂返工
ALTER TABLE mfg_order ADD COLUMN rework_of_batch_id BIGINT;
ALTER TABLE mfg_order ADD COLUMN rework_reason VARCHAR(500);
ALTER TABLE mfg_order ADD COLUMN rework_assessment VARCHAR(500);
ALTER TABLE mfg_order ADD COLUMN rework_plan VARCHAR(1000);
ALTER TABLE mfg_order ADD COLUMN rework_doc_no VARCHAR(60);
ALTER TABLE mfg_order ADD CONSTRAINT fk_mfg_order_rework FOREIGN KEY (rework_of_batch_id) REFERENCES batch (id);
-- 返工批次的生产日期和有效期沿用原批次，返工日期另记
ALTER TABLE mo_output ADD COLUMN rework_date DATE;

-- 受托厂扣款：冲减加工费、赔偿物料损失等，受托厂确认后在下一张委外对账单里扣
CREATE TABLE oem_charge (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    charge_no          VARCHAR(40)    NOT NULL,
    factory_id         BIGINT         NOT NULL,
    mo_id              BIGINT         NOT NULL,
    batch_id           BIGINT,
    -- FEE 冲减加工费、MATERIAL 物料损失、OVERUSE 物料超耗、OTHER 其他
    kind               VARCHAR(12)    NOT NULL,
    amount             DECIMAL(18, 2) NOT NULL,
    tax_rate           DECIMAL(5, 2)  NOT NULL DEFAULT 0,
    reason             VARCHAR(300)   NOT NULL,
    -- PENDING 待受托厂确认、CONFIRMED 已确认、DISPUTED 有异议、CANCELLED 已作废
    status             VARCHAR(12)    NOT NULL,
    dispute_note       VARCHAR(300),
    confirmed_by       VARCHAR(64),
    confirmed_at       DATETIME,
    -- 不用门户的凭书面确认登记：确认日期和凭证
    confirmed_on       DATE,
    confirm_reference  VARCHAR(100),
    statement_id       BIGINT,
    created_by         VARCHAR(64)    NOT NULL,
    created_at         DATETIME       NOT NULL,
    cancelled_by       VARCHAR(64),
    cancelled_at       DATETIME,
    cancel_reason      VARCHAR(300),
    CONSTRAINT uk_oem_charge_no UNIQUE (charge_no),
    CONSTRAINT fk_oem_charge_factory FOREIGN KEY (factory_id) REFERENCES partner (id),
    CONSTRAINT fk_oem_charge_mo FOREIGN KEY (mo_id) REFERENCES mfg_order (id),
    CONSTRAINT fk_oem_charge_batch FOREIGN KEY (batch_id) REFERENCES batch (id)
);
CREATE INDEX idx_oem_charge_factory ON oem_charge (factory_id, status);
CREATE INDEX idx_oem_charge_statement ON oem_charge (statement_id);

-- 扣款在对账单里是负数行，不一定对应成品批次（整批报废的没有批次）
ALTER TABLE supplier_statement_line ADD COLUMN charge_id BIGINT;
ALTER TABLE supplier_statement_line MODIFY COLUMN batch_id BIGINT NULL;
