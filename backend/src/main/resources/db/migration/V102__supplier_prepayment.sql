-- 采购预付款（V102）：对应一张采购单或委托单，另一位财务签批后付款，对账单审批时抵扣，用不完的由供应商退回。
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
CREATE TABLE supplier_prepayment (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    prepay_no VARCHAR(40) NOT NULL,
    partner_id BIGINT NOT NULL,
    po_id BIGINT,
    mo_id BIGINT,
    amount DECIMAL(18, 2) NOT NULL,
    terms VARCHAR(300) NOT NULL,
    due_on DATE NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_by VARCHAR(64) NOT NULL,
    created_at DATETIME NOT NULL,
    approved_by VARCHAR(64),
    approved_at DATETIME,
    paid_on DATE,
    used_amount DECIMAL(18, 2) NOT NULL DEFAULT 0,
    refunded_amount DECIMAL(18, 2) NOT NULL DEFAULT 0,
    cancelled_by VARCHAR(64),
    cancelled_at DATETIME,
    cancel_reason VARCHAR(300),
    CONSTRAINT uk_supplier_prepayment_no UNIQUE (prepay_no),
    CONSTRAINT fk_supplier_prepayment_partner FOREIGN KEY (partner_id) REFERENCES partner (id),
    CONSTRAINT fk_supplier_prepayment_po FOREIGN KEY (po_id) REFERENCES purchase_order (id),
    CONSTRAINT fk_supplier_prepayment_mo FOREIGN KEY (mo_id) REFERENCES mfg_order (id)
);
CREATE INDEX idx_supplier_prepayment_status ON supplier_prepayment (status);

-- 预付款的付款、退回没有对账单；抵扣（PREPAY）两边都有。
ALTER TABLE supplier_payment MODIFY COLUMN statement_id BIGINT NULL;
ALTER TABLE supplier_payment ADD COLUMN prepayment_id BIGINT;
ALTER TABLE supplier_payment ADD CONSTRAINT fk_payment_prepayment FOREIGN KEY (prepayment_id) REFERENCES supplier_prepayment (id);
