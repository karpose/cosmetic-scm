-- 产品执行的标准（《化妆品注册备案资料管理规定》第三十条、附15、附16）：按产品分版本，质量安全负责人签批，随注册备案生效。
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。

CREATE TABLE product_standard (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    fg_item_id          BIGINT        NOT NULL,
    version_no          INT           NOT NULL,
    -- 全成分按哪个配方版本列
    formula_version_id  BIGINT        NOT NULL,
    status              VARCHAR(12)   NOT NULL,
    process_summary     VARCHAR(4000) NOT NULL,
    usage_method        VARCHAR(1000) NOT NULL,
    warnings            VARCHAR(1000),
    storage_condition   VARCHAR(500)  NOT NULL,
    shelf_months        INT           NOT NULL,
    -- 使用期限的其他说明，如开封后使用期限
    shelf_note          VARCHAR(200),
    change_note         VARCHAR(300)  NOT NULL,
    reject_note         VARCHAR(300),
    created_by          VARCHAR(64)   NOT NULL,
    created_at          DATETIME      NOT NULL,
    signed_by           VARCHAR(64),
    signed_at           DATETIME,
    CONSTRAINT uk_product_standard UNIQUE (fg_item_id, version_no),
    CONSTRAINT fk_product_standard_item FOREIGN KEY (fg_item_id) REFERENCES item (id),
    CONSTRAINT fk_product_standard_formula FOREIGN KEY (formula_version_id) REFERENCES formula_version (id)
);

CREATE TABLE product_standard_ingredient (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    standard_id  BIGINT        NOT NULL,
    line_no      INT           NOT NULL,
    item_id      BIGINT        NOT NULL,
    name         VARCHAR(120)  NOT NULL,
    purpose      VARCHAR(100)  NOT NULL,
    CONSTRAINT uk_product_standard_ingredient UNIQUE (standard_id, item_id),
    CONSTRAINT fk_product_standard_ingredient FOREIGN KEY (standard_id) REFERENCES product_standard (id),
    CONSTRAINT fk_product_standard_ingredient_item FOREIGN KEY (item_id) REFERENCES item (id)
);

CREATE TABLE product_standard_line (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    standard_id  BIGINT        NOT NULL,
    line_no      INT           NOT NULL,
    -- SENSORY 感官指标、MICRO_CHEM 微生物和理化指标
    section      VARCHAR(12)   NOT NULL,
    name         VARCHAR(60)   NOT NULL,
    min_value    DECIMAL(18, 4),
    max_value    DECIMAL(18, 4),
    unit         VARCHAR(20),
    criteria     VARCHAR(200),
    -- 逗号分隔的质量管理措施，感官指标可以不填
    measures     VARCHAR(100),
    remark       VARCHAR(500),
    CONSTRAINT uk_product_standard_line UNIQUE (standard_id, line_no),
    CONSTRAINT fk_product_standard_line FOREIGN KEY (standard_id) REFERENCES product_standard (id)
);

-- 这条注册备案填报的是哪一版；V85 以前的为空，由质量安全负责人照备案资料补登
ALTER TABLE product_filing ADD COLUMN standard_id BIGINT;
ALTER TABLE product_filing ADD CONSTRAINT fk_product_filing_standard FOREIGN KEY (standard_id) REFERENCES product_standard (id);
