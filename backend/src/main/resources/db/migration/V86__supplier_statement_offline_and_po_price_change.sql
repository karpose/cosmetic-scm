-- 没有启用门户账号的供应商，采购凭回签单代为确认采购对账单：记回签日期和凭证号
ALTER TABLE supplier_statement ADD COLUMN confirmed_on DATE;
ALTER TABLE supplier_statement ADD COLUMN confirm_reference VARCHAR(100);

-- 采购单改价高于定标价（没有定标的看下单日的协议价）时，要另一个人签批后才生效
CREATE TABLE po_price_change (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    po_id          BIGINT       NOT NULL,
    -- PENDING 待签批、APPROVED 已同意、REJECTED 已退回
    status         VARCHAR(12)  NOT NULL,
    reason         VARCHAR(300) NOT NULL,
    requested_by   VARCHAR(64)  NOT NULL,
    requested_at   DATETIME     NOT NULL,
    decided_by     VARCHAR(64),
    decided_at     DATETIME,
    decision_note  VARCHAR(300),
    CONSTRAINT fk_po_price_change_po FOREIGN KEY (po_id) REFERENCES purchase_order (id)
);
CREATE INDEX idx_po_price_change_status ON po_price_change (status);

CREATE TABLE po_price_change_line (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    change_id       BIGINT         NOT NULL,
    po_line_id      BIGINT         NOT NULL,
    -- 申请时的单价和对照的价格，签批人据此判断
    old_price       DECIMAL(18, 4),
    old_tax_rate    DECIMAL(5, 2),
    unit_price      DECIMAL(18, 4) NOT NULL,
    tax_rate        DECIMAL(5, 2)  NOT NULL,
    reference_price DECIMAL(18, 4),
    -- AWARD 定标价、CONTRACT 协议价
    reference_type  VARCHAR(12),
    CONSTRAINT uk_po_price_change_line UNIQUE (change_id, po_line_id),
    CONSTRAINT fk_po_price_change_line FOREIGN KEY (change_id) REFERENCES po_price_change (id),
    CONSTRAINT fk_po_price_change_po_line FOREIGN KEY (po_line_id) REFERENCES po_line (id)
);
