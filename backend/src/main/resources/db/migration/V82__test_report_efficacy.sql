-- 产品检验报告和功效宣称评价（《化妆品注册备案资料管理规定》第三十三条；《化妆品功效宣称评价规范》；
-- 国家药监局 2023 年第 13 号、2026 年第 70 号公告）。登记、签批、作废沿用合规资料 compliance_doc。
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。

-- 产品宣称的功效，和注册备案的分类编码、标签一致
CREATE TABLE product_claim (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    fg_item_id     BIGINT        NOT NULL,
    claim          VARCHAR(20)   NOT NULL,
    -- 新功效、原料功效、量化指标的具体内容
    detail         VARCHAR(200),
    -- 只靠物理作用，并且标签上明确写了
    physical_only  BOOLEAN       NOT NULL,
    -- 作用部位只有头发
    hair_only      BOOLEAN       NOT NULL,
    created_by     VARCHAR(64)   NOT NULL,
    created_at     DATETIME      NOT NULL,
    CONSTRAINT uk_product_claim UNIQUE (fg_item_id, claim),
    CONSTRAINT fk_product_claim_item FOREIGN KEY (fg_item_id) REFERENCES item (id)
);

-- 检验报告：受检样品的生产企业和批号
ALTER TABLE compliance_doc ADD COLUMN factory_id BIGINT;
ALTER TABLE compliance_doc ADD COLUMN sample_lot VARCHAR(60);
-- 共用配方体系近似产品的报告：代表产品的那份资料，和近似、等效的说明
ALTER TABLE compliance_doc ADD COLUMN shared_from_id BIGINT;
ALTER TABLE compliance_doc ADD COLUMN share_note VARCHAR(500);
-- 功效宣称依据的摘要在指定网站公布
ALTER TABLE compliance_doc ADD COLUMN summary_date DATE;
ALTER TABLE compliance_doc ADD COLUMN summary_ref VARCHAR(200);
ALTER TABLE compliance_doc ADD COLUMN summary_by VARCHAR(64);
ALTER TABLE compliance_doc ADD CONSTRAINT fk_compliance_doc_factory FOREIGN KEY (factory_id) REFERENCES partner (id);
ALTER TABLE compliance_doc ADD CONSTRAINT fk_compliance_doc_shared FOREIGN KEY (shared_from_id) REFERENCES compliance_doc (id);

CREATE TABLE compliance_test_line (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    doc_id        BIGINT        NOT NULL,
    -- MICRO_CHEM 微生物与理化、TOXICOLOGY 毒理学、HUMAN_SAFETY 人体安全性
    category      VARCHAR(20)   NOT NULL,
    -- PASS 合格、FAIL 不合格、WAIVED 免于提交
    outcome       VARCHAR(12)   NOT NULL,
    lab_kind      VARCHAR(12),
    lab_name      VARCHAR(100),
    report_no     VARCHAR(60),
    report_date   DATE,
    waiver_basis  VARCHAR(20),
    -- 检验了哪些项目；免于提交的写具体依据
    content       VARCHAR(500),
    CONSTRAINT uk_compliance_test_line UNIQUE (doc_id, category),
    CONSTRAINT fk_compliance_test_line_doc FOREIGN KEY (doc_id) REFERENCES compliance_doc (id)
);

CREATE TABLE compliance_claim_line (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    doc_id         BIGINT        NOT NULL,
    claim          VARCHAR(20)   NOT NULL,
    -- 逗号分隔的评价方式
    methods        VARCHAR(60)   NOT NULL,
    lab_kind       VARCHAR(12)   NOT NULL,
    lab_name       VARCHAR(100)  NOT NULL,
    method_source  VARCHAR(12)   NOT NULL,
    report_no      VARCHAR(60),
    result         VARCHAR(500)  NOT NULL,
    CONSTRAINT uk_compliance_claim_line UNIQUE (doc_id, claim),
    CONSTRAINT fk_compliance_claim_line_doc FOREIGN KEY (doc_id) REFERENCES compliance_doc (id)
);
