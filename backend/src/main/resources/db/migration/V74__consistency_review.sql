-- 生产一致性审核：成品 × 生产方，首次生产前审核一次，之后定期回顾（主体责任规定第十七条）
CREATE TABLE consistency_review (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    review_no          VARCHAR(40)  NOT NULL,
    kind               VARCHAR(10)  NOT NULL,                  -- FIRST 首次生产前 / PERIODIC 回顾性
    fg_item_id         BIGINT       NOT NULL,
    factory_id         BIGINT       NOT NULL,
    filing_id          BIGINT       NOT NULL,                  -- 对照的那条已完成的注册备案
    filing_no          VARCHAR(60),                            -- 编号快照
    formula_version_id BIGINT       NOT NULL,                  -- 送审时的生效配方
    artwork_ids        VARCHAR(500),                           -- 送审时已批准的标签设计稿 id，逗号分隔
    factory_name       VARCHAR(100) NOT NULL,                  -- 生产方快照
    factory_address    VARCHAR(200),
    factory_license    VARCHAR(100),
    process_basis      VARCHAR(500) NOT NULL,                  -- 对照的工艺规程名称、编号、版本
    note               VARCHAR(500),
    status             VARCHAR(10)  NOT NULL,                  -- PENDING / PASSED / FAILED / WITHDRAWN
    created_by         VARCHAR(64)  NOT NULL,
    created_at         DATETIME     NOT NULL,
    conclusion         VARCHAR(500),
    measures           VARCHAR(1000),                          -- 不一致时采取的风险控制措施
    deviation_id       BIGINT,
    reviewed_by        VARCHAR(64),
    reviewed_at        DATETIME,
    withdraw_reason    VARCHAR(300),
    withdrawn_by       VARCHAR(64),
    withdrawn_at       DATETIME,
    open_key           VARCHAR(50),                            -- 成品 id/生产方 id，审核完或撤回后置空
    CONSTRAINT uk_consistency_review_no UNIQUE (review_no),
    CONSTRAINT uk_consistency_review_open UNIQUE (open_key),
    CONSTRAINT fk_consistency_review_item FOREIGN KEY (fg_item_id) REFERENCES item (id),
    CONSTRAINT fk_consistency_review_factory FOREIGN KEY (factory_id) REFERENCES partner (id),
    CONSTRAINT fk_consistency_review_filing FOREIGN KEY (filing_id) REFERENCES product_filing (id),
    CONSTRAINT fk_consistency_review_formula FOREIGN KEY (formula_version_id) REFERENCES formula_version (id),
    CONSTRAINT fk_consistency_review_deviation FOREIGN KEY (deviation_id) REFERENCES deviation (id)
);
CREATE INDEX ix_consistency_review_status ON consistency_review (status);

CREATE TABLE consistency_review_item (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    review_id  BIGINT      NOT NULL,
    item       VARCHAR(12) NOT NULL,
    conform    BOOLEAN     NOT NULL,
    note       VARCHAR(300),
    CONSTRAINT uk_consistency_review_item UNIQUE (review_id, item),
    CONSTRAINT fk_consistency_item_review FOREIGN KEY (review_id) REFERENCES consistency_review (id)
);
