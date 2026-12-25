-- 物料进货查验记录和超收比例（《化妆品生产质量管理规范》第三十条第一款，委托方提供物料的按第五十四条第二款执行；
-- 检查要点委托生产版第 12 项）。语法同时兼容 MySQL 8 与 H2（MySQL 模式）。

-- 1. 来料验收：每批采购来的物料一条有效记录。只增不改，录错的重新登记，旧的留原因
CREATE TABLE receipt_check (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    batch_id        BIGINT       NOT NULL,
    -- 有效记录写批次 id，被更正的置空：一批只有一条有效记录
    dup_key         BIGINT,
    -- 送货单号或送货票证编号
    delivery_no     VARCHAR(60),
    -- 每项 OK 符合、ISSUE 不符、NA 不适用
    docs_result     VARCHAR(8)   NOT NULL,
    label_result    VARCHAR(8)   NOT NULL,
    cert_result     VARCHAR(8)   NOT NULL,
    package_result  VARCHAR(8)   NOT NULL,
    import_result   VARCHAR(8)   NOT NULL,
    -- 有不符时的具体情况
    issue_note      VARCHAR(500),
    checked_by      VARCHAR(64)  NOT NULL,
    checked_at      DATETIME     NOT NULL,
    -- 被重新登记的
    voided_by       VARCHAR(64),
    voided_at       DATETIME,
    void_reason     VARCHAR(300),
    CONSTRAINT uk_receipt_check_batch UNIQUE (dup_key),
    CONSTRAINT fk_receipt_check_batch FOREIGN KEY (batch_id) REFERENCES batch (id)
);

-- 2. 检验放行当时的验收情况：OK 符合、ISSUE 有不符、MISSING 没有记录。拒收、期初批次和 V92 以前的放行为空
ALTER TABLE quality_decision ADD COLUMN receipt_status VARCHAR(8);
-- 验收有不符仍放行的，质量部门写的处理说明
ALTER TABLE quality_decision ADD COLUMN receipt_note VARCHAR(300);

-- 3. 采购规则：没有验收记录的能不能检验放行；原料、包材允许超收的百分比（0 是不能超收）
ALTER TABLE purchase_rule ADD COLUMN require_receipt_check BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE purchase_rule ADD COLUMN over_receipt_rm_pct DECIMAL(5, 2) NOT NULL DEFAULT 0;
ALTER TABLE purchase_rule ADD COLUMN over_receipt_pk_pct DECIMAL(5, 2) NOT NULL DEFAULT 0;
