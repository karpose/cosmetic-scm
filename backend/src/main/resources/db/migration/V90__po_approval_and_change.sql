-- 采购单审批、变更留版本。语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
-- NONE 不用审批、PENDING 待审批、APPROVED 已审批、REJECTED 已退回。V90 以前的采购单都是 NONE
ALTER TABLE purchase_order ADD COLUMN approval_status VARCHAR(12) NOT NULL DEFAULT 'NONE';
-- 为什么要审批，不写金额
ALTER TABLE purchase_order ADD COLUMN approval_reason VARCHAR(200);
ALTER TABLE purchase_order ADD COLUMN approved_by VARCHAR(64);
ALTER TABLE purchase_order ADD COLUMN approved_at DATETIME;
ALTER TABLE purchase_order ADD COLUMN approval_note VARCHAR(300);
-- 待审批期间最后改单价或数量的人，不能审批这张单
ALTER TABLE purchase_order ADD COLUMN edited_by VARCHAR(64);
-- 第几版：审批后每次变更、改价加 1，打印稿上写明
ALTER TABLE purchase_order ADD COLUMN revision_no INT NOT NULL DEFAULT 1;
ALTER TABLE purchase_order ADD COLUMN revised_at DATETIME;
CREATE INDEX idx_purchase_order_approval ON purchase_order (approval_status);

-- 变更时加的行按加的那天看协议价，下单时的行为空
ALTER TABLE po_line ADD COLUMN added_on DATE;

-- 采购单含税金额达到多少要审批、达到多少要财务或管理员审批，空的是不按金额审批
ALTER TABLE purchase_rule ADD COLUMN approve_from DECIMAL(14, 2);
ALTER TABLE purchase_rule ADD COLUMN senior_from DECIMAL(14, 2);

-- 采购单变更：改数量、加行
CREATE TABLE po_change (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    po_id          BIGINT       NOT NULL,
    -- PENDING 待审批、APPLIED 已生效、REJECTED 已退回
    status         VARCHAR(12)  NOT NULL,
    reason         VARCHAR(300) NOT NULL,
    requested_by   VARCHAR(64)  NOT NULL,
    requested_at   DATETIME     NOT NULL,
    -- 直接生效的没有审批人
    decided_by     VARCHAR(64),
    decided_at     DATETIME,
    decision_note  VARCHAR(300),
    -- 生效后是第几版
    revision_no    INT,
    CONSTRAINT fk_po_change_po FOREIGN KEY (po_id) REFERENCES purchase_order (id)
);
CREATE INDEX idx_po_change_po ON po_change (po_id);
CREATE INDEX idx_po_change_status ON po_change (status);

CREATE TABLE po_change_line (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    change_id    BIGINT         NOT NULL,
    -- 空的是新加的行
    po_line_id   BIGINT,
    item_id      BIGINT         NOT NULL,
    old_qty      DECIMAL(18, 4),
    qty          DECIMAL(18, 4) NOT NULL,
    -- 只有新加的行填
    unit_price   DECIMAL(18, 4),
    tax_rate     DECIMAL(5, 2),
    maker_name   VARCHAR(100),
    CONSTRAINT fk_po_change_line_change FOREIGN KEY (change_id) REFERENCES po_change (id),
    CONSTRAINT fk_po_change_line_po_line FOREIGN KEY (po_line_id) REFERENCES po_line (id),
    CONSTRAINT fk_po_change_line_item FOREIGN KEY (item_id) REFERENCES item (id)
);
