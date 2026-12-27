-- V108: PLM 研发与注册备案模块完整性补齐
-- 1) 2025 完整版安全评估：安评人员资质档案、防腐挑战试验与包材相容性证据字段
-- 2) 5 维产品分类编码、使用方法（淋洗/驻留）、pH 范围与原料标准中文名
-- 3) 进口化妆品边界：境内责任人与境外生产企业 GMP 证明
-- 4) 配方行可选绑定指定生产商原料资料
-- 5) 实验室 100% 分相研发配方（Lab Formula）与一键转正式配方草稿
-- 6) 年度法定节假日与调休上班日历（用于延续申请期与留样地点 20 工作日精准计算）
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。

CREATE TABLE safety_assessor (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    name              VARCHAR(80)  NOT NULL,
    qualification     VARCHAR(200) NOT NULL,
    experience_years  INT          NOT NULL,
    cert_no           VARCHAR(80),
    valid_until       DATE,
    active            BOOLEAN      NOT NULL DEFAULT TRUE,
    note              VARCHAR(500),
    created_by        VARCHAR(64)  NOT NULL,
    created_at        DATETIME     NOT NULL
);
CREATE INDEX idx_safety_assessor_active ON safety_assessor (active, name);

ALTER TABLE compliance_doc ADD COLUMN assessor_id BIGINT;
ALTER TABLE compliance_doc ADD COLUMN safety_version VARCHAR(16);
ALTER TABLE compliance_doc ADD COLUMN preservative_status VARCHAR(16);
ALTER TABLE compliance_doc ADD COLUMN preservative_basis VARCHAR(300);
ALTER TABLE compliance_doc ADD COLUMN compatibility_status VARCHAR(16);
ALTER TABLE compliance_doc ADD COLUMN compatibility_basis VARCHAR(300);
ALTER TABLE compliance_doc ADD CONSTRAINT fk_compliance_doc_assessor FOREIGN KEY (assessor_id) REFERENCES safety_assessor (id);

ALTER TABLE item ADD COLUMN category_code VARCHAR(40);
ALTER TABLE item ADD COLUMN usage_method VARCHAR(16);
ALTER TABLE item ADD COLUMN ph_min DECIMAL(4, 2);
ALTER TABLE item ADD COLUMN ph_max DECIMAL(4, 2);
ALTER TABLE item ADD COLUMN std_cn_name VARCHAR(200);

ALTER TABLE product_filing ADD COLUMN domestic_agent VARCHAR(120);
ALTER TABLE product_filing ADD COLUMN overseas_gmp_ref VARCHAR(200);

ALTER TABLE formula_line ADD COLUMN raw_profile_id BIGINT;
ALTER TABLE formula_line ADD CONSTRAINT fk_formula_line_raw_profile FOREIGN KEY (raw_profile_id) REFERENCES raw_material_profile (id);

CREATE TABLE lab_formula (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id          BIGINT        NOT NULL,
    formula_code        VARCHAR(40)   NOT NULL,
    round_no            INT           NOT NULL,
    title               VARCHAR(160)  NOT NULL,
    target_net_g        DECIMAL(9, 3),
    process_params      VARCHAR(2000),
    status              VARCHAR(16)   NOT NULL,
    promoted_version_id BIGINT,
    created_by          VARCHAR(64)   NOT NULL,
    created_at          DATETIME      NOT NULL,
    CONSTRAINT uk_lab_formula_code UNIQUE (formula_code),
    CONSTRAINT fk_lab_formula_project FOREIGN KEY (project_id) REFERENCES npd_project (id),
    CONSTRAINT fk_lab_formula_version FOREIGN KEY (promoted_version_id) REFERENCES formula_version (id)
);
CREATE INDEX idx_lab_formula_project ON lab_formula (project_id, round_no);

CREATE TABLE lab_formula_line (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    lab_formula_id   BIGINT         NOT NULL,
    line_no          INT            NOT NULL,
    phase            VARCHAR(12)    NOT NULL,
    item_id          BIGINT,
    ingredient_name  VARCHAR(200)   NOT NULL,
    pct              DECIMAL(9, 4)  NOT NULL,
    purpose          VARCHAR(100),
    note             VARCHAR(300),
    CONSTRAINT fk_lab_line_formula FOREIGN KEY (lab_formula_id) REFERENCES lab_formula (id),
    CONSTRAINT fk_lab_line_item FOREIGN KEY (item_id) REFERENCES item (id)
);
CREATE INDEX idx_lab_line_formula ON lab_formula_line (lab_formula_id, line_no);

CREATE TABLE workday_calendar (
    cal_date    DATE         PRIMARY KEY,
    kind        VARCHAR(12)  NOT NULL,
    name        VARCHAR(60),
    created_by  VARCHAR(64)  NOT NULL,
    created_at  DATETIME     NOT NULL
);
