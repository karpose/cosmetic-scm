-- 采购杂费（V103）：运费、模具费、制版费等不对应批次的费用，另一位财务签批后进这家单位的下一张对账单。
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
CREATE TABLE purchase_fee (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    fee_no VARCHAR(40) NOT NULL,
    partner_id BIGINT NOT NULL,
    -- FREIGHT 运费、MOULD 模具费、PLATE 制版费、SAMPLE 打样费、TEST 检测费、OTHER 其他
    kind VARCHAR(12) NOT NULL,
    -- 含税金额，正数
    amount DECIMAL(18, 2) NOT NULL,
    tax_rate DECIMAL(5, 2) NOT NULL,
    incurred_on DATE NOT NULL,
    description VARCHAR(200) NOT NULL,
    -- 和哪张单有关，选填，最多填一个；可以是别家的单子（如物流公司送的那张采购单）
    po_id BIGINT,
    mo_id BIGINT,
    -- PENDING 待审批、APPROVED 已审批、CANCELLED 已作废
    status VARCHAR(12) NOT NULL,
    created_by VARCHAR(64) NOT NULL,
    created_at DATETIME NOT NULL,
    approved_by VARCHAR(64),
    approved_at DATETIME,
    -- 进了哪张对账单，作废对账单时清空
    statement_id BIGINT,
    cancelled_by VARCHAR(64),
    cancelled_at DATETIME,
    cancel_reason VARCHAR(300),
    CONSTRAINT uk_purchase_fee_no UNIQUE (fee_no),
    CONSTRAINT fk_purchase_fee_partner FOREIGN KEY (partner_id) REFERENCES partner (id),
    CONSTRAINT fk_purchase_fee_po FOREIGN KEY (po_id) REFERENCES purchase_order (id),
    CONSTRAINT fk_purchase_fee_mo FOREIGN KEY (mo_id) REFERENCES mfg_order (id),
    CONSTRAINT fk_purchase_fee_statement FOREIGN KEY (statement_id) REFERENCES supplier_statement (id)
);
CREATE INDEX idx_purchase_fee_status ON purchase_fee (status);

-- 对账单的杂费行：没有批次、采购行和委托单，数量记 1。
ALTER TABLE supplier_statement_line ADD COLUMN fee_id BIGINT;
ALTER TABLE supplier_statement_line ADD CONSTRAINT fk_statement_line_fee FOREIGN KEY (fee_id) REFERENCES purchase_fee (id);
