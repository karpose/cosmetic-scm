-- 原料资料：生产商、组成和原料安全信息文件（《化妆品注册备案资料管理规定》第二十九条、第四十二条；
-- 国家药监局 2026 年第 70 号公告第三条：注册备案时只填原料生产商名称，安全信息资料由企业存档备查）。
-- 签批后的组成参与禁用、限用校验：复配原料按各组分的含量折算，和配方里其他原料中的同一物质合计。
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
CREATE TABLE raw_material_profile (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    profile_no        VARCHAR(40)   NOT NULL,
    item_id           BIGINT        NOT NULL,
    -- SINGLE 单一成分、COMPOUND 复配、FRAGRANCE 香精、WATER 生产用水
    kind              VARCHAR(12)   NOT NULL,
    maker_name        VARCHAR(100)  NOT NULL,
    trade_name        VARCHAR(100),
    -- 质量规格
    grade             VARCHAR(200),
    -- 安全信息文件的编号、版本或日期
    file_ref          VARCHAR(100),
    -- 生产商给出的使用限制、建议添加量
    use_limits        VARCHAR(500),
    note              VARCHAR(500),
    -- PENDING 待签批、APPROVED 使用中、REJECTED 已退回、RETIRED 已停用
    status            VARCHAR(12)   NOT NULL,
    created_by        VARCHAR(64)   NOT NULL,
    created_at        DATETIME      NOT NULL,
    signed_by         VARCHAR(64),
    signed_at         DATETIME,
    reject_note       VARCHAR(300),
    retire_reason     VARCHAR(300),
    retired_by        VARCHAR(64),
    retired_at        DATETIME,
    -- 签批时，生产商、规格或组成有变化的，记下用到它、已经备案的成品编码；处理后写明怎么处理的
    filing_products   VARCHAR(1000),
    filing_note       VARCHAR(500),
    filing_by         VARCHAR(64),
    filing_at         DATETIME,
    CONSTRAINT uk_raw_profile_no UNIQUE (profile_no),
    CONSTRAINT fk_raw_profile_item FOREIGN KEY (item_id) REFERENCES item (id)
);
CREATE INDEX idx_raw_profile_item ON raw_material_profile (item_id, status);
CREATE INDEX idx_raw_profile_status ON raw_material_profile (status);

CREATE TABLE raw_material_component (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    profile_id   BIGINT         NOT NULL,
    line_no      INT            NOT NULL,
    cn_name      VARCHAR(200)   NOT NULL,
    inci_name    VARCHAR(200)   NOT NULL,
    -- 和法规目录对照用：去首尾空格、不分大小写和重音
    inci_key     VARCHAR(200)   NOT NULL,
    cas_no       VARCHAR(40),
    -- 复配百分比：注册备案配方表填的数
    pct          DECIMAL(9, 6)  NOT NULL,
    -- 生产商给的是范围时填上限，限量校验按它算
    max_pct      DECIMAL(9, 6),
    CONSTRAINT fk_raw_component_profile FOREIGN KEY (profile_id) REFERENCES raw_material_profile (id)
);
CREATE INDEX idx_raw_component_profile ON raw_material_component (profile_id);
CREATE INDEX idx_raw_component_inci ON raw_material_component (inci_key);
CREATE INDEX idx_raw_component_cas ON raw_material_component (cas_no);
