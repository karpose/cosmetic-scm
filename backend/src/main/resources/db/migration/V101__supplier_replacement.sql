-- 供应商换货（V101）：退给供应商的物料可以选换货，换来的货按原采购单入库、按原单价结算。
-- 以前的退供单都按退货冲减处理，不用补数据。语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
ALTER TABLE supplier_return ADD COLUMN replace_goods BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE supplier_return ADD COLUMN replace_expected_on DATE;
ALTER TABLE supplier_return ADD COLUMN replace_promised_on DATE;
ALTER TABLE supplier_return ADD COLUMN replace_shipped_on DATE;
ALTER TABLE supplier_return ADD COLUMN replace_carrier VARCHAR(60);
ALTER TABLE supplier_return ADD COLUMN replace_tracking_no VARCHAR(60);
ALTER TABLE supplier_return ADD COLUMN replace_reply_by VARCHAR(60);
ALTER TABLE supplier_return ADD COLUMN replace_reply_at DATETIME;
ALTER TABLE supplier_return ADD COLUMN replaced_qty DECIMAL(18, 4) NOT NULL DEFAULT 0;
ALTER TABLE supplier_return ADD COLUMN replace_closed_by VARCHAR(60);
ALTER TABLE supplier_return ADD COLUMN replace_closed_at DATETIME;
ALTER TABLE supplier_return ADD COLUMN replace_close_reason VARCHAR(300);

-- 换来的每一批。批次本身的来源仍是原采购单，这里记它顶替哪张退供单。
CREATE TABLE supplier_replacement (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    return_id BIGINT NOT NULL,
    batch_id BIGINT NOT NULL,
    qty DECIMAL(18, 4) NOT NULL,
    received_by VARCHAR(60),
    received_at DATETIME NOT NULL,
    CONSTRAINT uk_supplier_replacement_batch UNIQUE (batch_id),
    CONSTRAINT fk_supplier_replacement_return FOREIGN KEY (return_id) REFERENCES supplier_return (id),
    CONSTRAINT fk_supplier_replacement_batch FOREIGN KEY (batch_id) REFERENCES batch (id)
);
