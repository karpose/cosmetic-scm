-- 在库产品定期检查（《化妆品生产质量管理规范》第五十九条；检查要点委托生产版第 20 项第 3 点）。
-- 仓库按周期检查在库成品，变质的、超过使用期限的要及时处理。周期由企业定（scm.storage-env.stock-check-interval-months）。
-- 一个仓库一天只能有一条有效检查（dup_key 唯一，作废后置空）。记录只增不改，录错的写原因作废。
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
CREATE TABLE stock_check (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    check_no        VARCHAR(40)   NOT NULL,
    warehouse_id    BIGINT        NOT NULL,
    checked_on      DATE          NOT NULL,
    note            VARCHAR(300),
    -- 有效记录为“仓库 id/检查日”，作废后置空
    dup_key         VARCHAR(40),
    voided          BOOLEAN       NOT NULL,
    void_reason     VARCHAR(300),
    voided_by       VARCHAR(64),
    voided_at       DATETIME,
    created_by      VARCHAR(64)   NOT NULL,
    created_at      DATETIME      NOT NULL,
    CONSTRAINT uk_stock_check_no UNIQUE (check_no),
    CONSTRAINT uk_stock_check_dup UNIQUE (dup_key),
    CONSTRAINT fk_stock_check_wh FOREIGN KEY (warehouse_id) REFERENCES warehouse (id)
);
CREATE INDEX idx_stock_check_date ON stock_check (checked_on);

-- 检查时这个仓库在库的每个成品批次一行，数量和有效期是当时的快照
CREATE TABLE stock_check_line (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    check_id        BIGINT        NOT NULL,
    batch_id        BIGINT        NOT NULL,
    qty             DECIMAL(18,4) NOT NULL,
    exp_date        DATE,
    -- NORMAL 正常、ABNORMAL 异常（疑似变质、破损、受污染）、EXPIRED 超过使用期限（系统判定）
    result          VARCHAR(10)   NOT NULL,
    -- 异常情况、处理安排
    note            VARCHAR(300),
    -- 异常生成或并入的偏差
    deviation_id    BIGINT,
    CONSTRAINT uk_stock_check_line UNIQUE (check_id, batch_id),
    CONSTRAINT fk_stock_check_line_check FOREIGN KEY (check_id) REFERENCES stock_check (id),
    CONSTRAINT fk_stock_check_line_batch FOREIGN KEY (batch_id) REFERENCES batch (id),
    CONSTRAINT fk_stock_check_line_dev FOREIGN KEY (deviation_id) REFERENCES deviation (id)
);
CREATE INDEX idx_stock_check_line_batch ON stock_check_line (batch_id);
