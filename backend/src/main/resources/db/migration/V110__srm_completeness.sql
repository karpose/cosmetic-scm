-- SRM 供应商与采购完整性增强（V109）：
-- 1. 供应商门户拒单记录（purchase_order）
-- 2. 采购单变更支持变更生产企业（po_change_line.old_maker_name）
-- 3. 供应商重大条件变化支持暂停新下单（supplier_change.pause_order）
-- 4. 采购申请转询价比价关联表（rfq_request_link），定标后自动回写采购申请进度
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。

ALTER TABLE purchase_order ADD COLUMN supplier_rejected_at DATETIME;
ALTER TABLE purchase_order ADD COLUMN supplier_rejected_by VARCHAR(64);
ALTER TABLE purchase_order ADD COLUMN supplier_reject_reason VARCHAR(300);

ALTER TABLE po_change_line ADD COLUMN old_maker_name VARCHAR(100);

ALTER TABLE supplier_change ADD COLUMN pause_order BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE rfq_request_link (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    rfq_id          BIGINT         NOT NULL,
    rfq_line_id     BIGINT         NOT NULL,
    request_line_id BIGINT         NOT NULL,
    qty             DECIMAL(18, 4) NOT NULL,
    CONSTRAINT fk_rfq_request_link_rfq FOREIGN KEY (rfq_id) REFERENCES rfq (id),
    CONSTRAINT fk_rfq_request_link_rfq_line FOREIGN KEY (rfq_line_id) REFERENCES rfq_line (id),
    CONSTRAINT fk_rfq_request_link_req_line FOREIGN KEY (request_line_id) REFERENCES purchase_request_line (id)
);
CREATE INDEX idx_rfq_request_link_rfq ON rfq_request_link (rfq_id);
CREATE INDEX idx_rfq_request_link_req_line ON rfq_request_link (request_line_id);
