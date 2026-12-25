-- 关键原料目录和关键原料留样（《化妆品生产质量管理规范》第三十条第二款、第二十八条第二款，委托方提供物料的按第五十四条第二款执行；
-- 检查要点委托生产版第 12 项）。哪些原料是关键原料由质量部定，系统不预置、不判断。语法同时兼容 MySQL 8 与 H2（MySQL 模式）。

-- 1. 关键原料目录：每种原料的认定理由和留样要求，登记后由质量安全负责人签批
CREATE TABLE key_material (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    entry_no       VARCHAR(40)    NOT NULL,
    item_id        BIGINT         NOT NULL,
    -- 为什么列为关键原料
    reason         VARCHAR(500)   NOT NULL,
    -- 原料规格，印在留样标签上
    spec           VARCHAR(200)   NOT NULL,
    -- 贮存条件，印在留样标签上
    storage_req    VARCHAR(200)   NOT NULL,
    -- 每批至少留多少（物料单位），要满足原料质量检验的要求
    min_qty        DECIMAL(18, 4) NOT NULL,
    -- 数量怎么定的，如全项检验一次要 50 g，留 2 次的量
    qty_basis      VARCHAR(300)   NOT NULL,
    -- 原料有效期届满后再保存几个月。法规没有规定，由企业定
    keep_months    INT            NOT NULL,
    -- PENDING 待签批、APPROVED 在目录内、REJECTED 已退回、RETIRED 已移出
    status         VARCHAR(12)    NOT NULL,
    -- 从什么时候起列为关键原料。重新登记替换旧记录的沿用旧的
    effective_from DATETIME,
    created_by     VARCHAR(64)    NOT NULL,
    created_at     DATETIME       NOT NULL,
    signed_by      VARCHAR(64),
    signed_at      DATETIME,
    reject_note    VARCHAR(300),
    retire_reason  VARCHAR(300),
    retired_by     VARCHAR(64),
    retired_at     DATETIME,
    CONSTRAINT uk_key_material_no UNIQUE (entry_no),
    CONSTRAINT fk_key_material_item FOREIGN KEY (item_id) REFERENCES item (id)
);
CREATE INDEX idx_key_material_item ON key_material (item_id, status);
CREATE INDEX idx_key_material_status ON key_material (status);

-- 2. 关键原料留样：每批一份有效记录，数量从库存扣。标签内容存快照
CREATE TABLE raw_sample (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    sample_no     VARCHAR(40)    NOT NULL,
    batch_id      BIGINT         NOT NULL,
    -- 有效记录写批次 id，作废的置空：一批只有一份有效留样
    dup_key       BIGINT,
    -- 登记时依据的目录记录
    entry_id      BIGINT         NOT NULL,
    qty           DECIMAL(18, 4) NOT NULL,
    remaining_qty DECIMAL(18, 4) NOT NULL,
    warehouse_id  BIGINT         NOT NULL,
    location      VARCHAR(100)   NOT NULL,
    maker_name    VARCHAR(100)   NOT NULL,
    spec          VARCHAR(200)   NOT NULL,
    storage_req   VARCHAR(200)   NOT NULL,
    keep_months   INT            NOT NULL,
    retain_until  DATE           NOT NULL,
    -- HELD 在库、USED_UP 已用完、DESTROYED 已销毁
    status        VARCHAR(12)    NOT NULL,
    created_by    VARCHAR(64)    NOT NULL,
    created_at    DATETIME       NOT NULL,
    voided_by     VARCHAR(64),
    voided_at     DATETIME,
    void_reason   VARCHAR(300),
    CONSTRAINT uk_raw_sample_no UNIQUE (sample_no),
    CONSTRAINT uk_raw_sample_batch UNIQUE (dup_key),
    CONSTRAINT fk_raw_sample_batch FOREIGN KEY (batch_id) REFERENCES batch (id),
    CONSTRAINT fk_raw_sample_entry FOREIGN KEY (entry_id) REFERENCES key_material (id)
);
CREATE INDEX idx_raw_sample_due ON raw_sample (status, retain_until);

-- 领用和销毁
CREATE TABLE raw_sample_txn (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    sample_id  BIGINT         NOT NULL,
    txn_type   VARCHAR(12)    NOT NULL,
    qty        DECIMAL(18, 4) NOT NULL,
    reason     VARCHAR(300)   NOT NULL,
    done_by    VARCHAR(64)    NOT NULL,
    done_at    DATETIME       NOT NULL,
    CONSTRAINT fk_raw_sample_txn FOREIGN KEY (sample_id) REFERENCES raw_sample (id)
);

-- 3. 物料检验放行当时的留样情况：OK 已留样、MISSING 没有留样。不在目录内的、拒收、期初批次和 V95 以前的放行为空
ALTER TABLE quality_decision ADD COLUMN sample_status VARCHAR(8);

-- 4. 采购规则：关键原料没有留样的能不能检验放行。FALSE 只提醒，质量安全负责人在“采购规则”页改
ALTER TABLE purchase_rule ADD COLUMN require_raw_sample BOOLEAN NOT NULL DEFAULT FALSE;
