-- 采购周期、起订量和订货倍数（V100）：按供应商 × 物料、生产方 × 成品（半成品）登记，补货建议、下单和齐套预检用。
-- 不是价格，所有内部岗位能看。语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
CREATE TABLE supply_term (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    partner_id BIGINT NOT NULL,
    item_id BIGINT NOT NULL,
    lead_days INT,
    min_order_qty DECIMAL(18, 4),
    order_multiple DECIMAL(18, 4),
    note VARCHAR(300),
    updated_by VARCHAR(60),
    updated_at DATETIME NOT NULL,
    CONSTRAINT uk_supply_term UNIQUE (partner_id, item_id)
);

CREATE INDEX idx_supply_term_item ON supply_term (item_id);
