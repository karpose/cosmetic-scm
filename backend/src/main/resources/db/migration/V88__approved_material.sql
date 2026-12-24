-- 合格物料供应商名录：供应商 × 物料 × 生产企业（GMP 第二十八条第二款；检查要点：名录包括供应商名称、地址和联系方式，
-- 以及物料名称、质量要求、生产企业名称）。供应商能不能下单照旧看审核结论，这张表管它能供哪些物料、哪家生产的。
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
CREATE TABLE approved_material (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    entry_no       VARCHAR(40)  NOT NULL,
    supplier_id    BIGINT       NOT NULL,
    item_id        BIGINT       NOT NULL,
    -- 实际生产这种物料的企业，可以就是供应商自己
    maker_name     VARCHAR(100) NOT NULL,
    maker_address  VARCHAR(200),
    -- 质量要求：执行的标准、规格、等级
    quality_req    VARCHAR(500) NOT NULL,
    -- 审核评价依据：资质、样品检验、现场审核等
    basis          VARCHAR(500) NOT NULL,
    -- PENDING 待签批、APPROVED 在名录内、REJECTED 已退回、RETIRED 已移出
    status         VARCHAR(12)  NOT NULL,
    created_by     VARCHAR(64)  NOT NULL,
    created_at     DATETIME     NOT NULL,
    signed_by      VARCHAR(64),
    signed_at      DATETIME,
    -- 签批时这家供应商最近一次审核，名录里没有审核记录的旧供应商为空
    audit_id       BIGINT,
    reject_note    VARCHAR(300),
    retire_reason  VARCHAR(300),
    retired_by     VARCHAR(64),
    retired_at     DATETIME,
    CONSTRAINT uk_approved_material_no UNIQUE (entry_no),
    CONSTRAINT fk_approved_material_supplier FOREIGN KEY (supplier_id) REFERENCES partner (id),
    CONSTRAINT fk_approved_material_item FOREIGN KEY (item_id) REFERENCES item (id)
);
CREATE INDEX idx_approved_material_source ON approved_material (supplier_id, item_id);
CREATE INDEX idx_approved_material_item ON approved_material (item_id, status);
CREATE INDEX idx_approved_material_status ON approved_material (status);

-- 采购单写明要哪家生产的；收货按包装标签登记实际的生产企业。V88 以前的为空
ALTER TABLE po_line ADD COLUMN maker_name VARCHAR(100);
ALTER TABLE batch ADD COLUMN maker_name VARCHAR(100);

-- 物料检验放行时来源的核对结果（ApprovedSourceRule.State），之后补名录不改变已放行批次的结论。V88 以前的放行为空
ALTER TABLE quality_decision ADD COLUMN source_status VARCHAR(16);

-- 没有列入名录的来源能不能下单和放行：FALSE 只提醒，TRUE 拦住。质量安全负责人在“采购规则”页改
ALTER TABLE purchase_rule ADD COLUMN require_listed_source BOOLEAN NOT NULL DEFAULT FALSE;
