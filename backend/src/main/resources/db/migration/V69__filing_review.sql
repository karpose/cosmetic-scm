-- 注册备案资料提交前由质量安全负责人审核；普通化妆品年度报告提交前审核（主体责任规定第十六条）
ALTER TABLE product_filing ADD COLUMN apply_kind VARCHAR(10);             -- INITIAL 首次 / CHANGE 变更 / RENEWAL 延续；V69 以前的为空
ALTER TABLE product_filing ADD COLUMN prepared_by VARCHAR(64);            -- 最近一次送审的人，审核人不能是他
ALTER TABLE product_filing ADD COLUMN reviewed_by VARCHAR(64);            -- 审核通过的质量安全负责人；V69 以前提交的为空
ALTER TABLE product_filing ADD COLUMN reviewed_at DATETIME;
ALTER TABLE product_filing ADD COLUMN reviewed_formula VARCHAR(64);       -- 审核通过时配方内容的 SHA-256，提交前核对有没有再改

CREATE TABLE annual_report (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    fg_item_id     BIGINT        NOT NULL,
    report_year    INT           NOT NULL,                                -- 提交年度，报告的是上一年的情况
    filing_no      VARCHAR(60),                                           -- 备案编号快照
    production     VARCHAR(1000) NOT NULL,                                -- 生产、进口情况
    compliance     VARCHAR(1000) NOT NULL,                                -- 符合法律法规、强制性国家标准、技术规范的情况
    status         VARCHAR(12)   NOT NULL,
    created_by     VARCHAR(64)   NOT NULL,
    created_at     DATETIME      NOT NULL,
    prepared_by    VARCHAR(64)   NOT NULL,
    reviewed_by    VARCHAR(64),
    reviewed_at    DATETIME,
    submitted_date DATE,
    receipt_no     VARCHAR(60),
    submitted_by   VARCHAR(64),
    void_reason    VARCHAR(300),
    voided_by      VARCHAR(64),
    voided_at      DATETIME,
    dup_key        VARCHAR(40),                                           -- 成品 id/年度，作废后置空
    CONSTRAINT uk_annual_report UNIQUE (dup_key),
    CONSTRAINT fk_annual_report_item FOREIGN KEY (fg_item_id) REFERENCES item (id)
);
CREATE INDEX ix_annual_report_year ON annual_report (report_year);

-- 每一轮审核一条，只增不改；整改情况在重新送审时补在未通过的那一轮上
CREATE TABLE filing_review (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    subject      VARCHAR(10)   NOT NULL,                                  -- FILING / ANNUAL
    subject_id   BIGINT        NOT NULL,
    round_no     INT           NOT NULL,
    passed       BOOLEAN       NOT NULL,
    conclusion   VARCHAR(500),
    reviewed_by  VARCHAR(64)   NOT NULL,
    reviewed_at  DATETIME      NOT NULL,
    fix_note     VARCHAR(500),
    fixed_by     VARCHAR(64),
    fixed_at     DATETIME,
    CONSTRAINT uk_filing_review UNIQUE (subject, subject_id, round_no)
);

CREATE TABLE filing_review_item (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    review_id  BIGINT       NOT NULL,
    item       VARCHAR(20)  NOT NULL,
    result     VARCHAR(8)   NOT NULL,                                     -- PASS / FIX / NA
    note       VARCHAR(300),
    CONSTRAINT uk_filing_review_item UNIQUE (review_id, item),
    CONSTRAINT fk_filing_review_item FOREIGN KEY (review_id) REFERENCES filing_review (id)
);
