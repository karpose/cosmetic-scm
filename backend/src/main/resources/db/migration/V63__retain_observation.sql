-- 留样定期观察（《化妆品生产质量管理规范》第十八条、第五十六条；检查要点委托生产版第 16 项第 3、4 点）。
-- 质量部门按留样管理制度定期观察在库留样，记录使用期限内的质量情况；使用期限内观察异常的自动生成偏差，分析原因，必要时召回。
-- 一份留样一天只能有一条有效记录（dup_key 唯一，作废后置空）。记录只增不改，录错的写原因作废。
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
CREATE TABLE retain_observation (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    sample_id         BIGINT        NOT NULL,
    batch_id          BIGINT        NOT NULL,
    observed_on       DATE          NOT NULL,
    -- NORMAL 正常、ABNORMAL 异常（疑似变质）
    result            VARCHAR(10)   NOT NULL,
    -- 看了哪些方面（RetainCheck，逗号隔开）：APPEARANCE 外观性状、COLOR 色泽、ODOR 气味、SEAL 包装密封、LABEL 标签
    checks            VARCHAR(60)   NOT NULL,
    note              VARCHAR(300),
    -- 观察时批次的限期使用日期和是否在使用期限内（快照）
    exp_date          DATE,
    within_shelf_life BOOLEAN       NOT NULL,
    -- 使用期限内异常生成或并入的偏差
    deviation_id      BIGINT,
    -- 有效记录为“留样 id/观察日”，作废后置空
    dup_key           VARCHAR(40),
    voided            BOOLEAN       NOT NULL,
    void_reason       VARCHAR(300),
    voided_by         VARCHAR(64),
    voided_at         DATETIME,
    created_by        VARCHAR(64)   NOT NULL,
    created_at        DATETIME      NOT NULL,
    CONSTRAINT uk_retain_obs_dup UNIQUE (dup_key),
    CONSTRAINT fk_retain_obs_sample FOREIGN KEY (sample_id) REFERENCES retain_sample (id),
    CONSTRAINT fk_retain_obs_batch FOREIGN KEY (batch_id) REFERENCES batch (id),
    CONSTRAINT fk_retain_obs_deviation FOREIGN KEY (deviation_id) REFERENCES deviation (id)
);
CREATE INDEX idx_retain_obs_sample ON retain_observation (sample_id, observed_on);
CREATE INDEX idx_retain_obs_date ON retain_observation (observed_on);
