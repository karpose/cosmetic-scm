-- 物料供应商的采购合同和质量协议、多种证照、条件变化的评估（《化妆品生产质量管理规范》第二十八条第一款；
-- 检查要点委托生产版第 12 项）。语法同时兼容 MySQL 8 与 H2（MySQL 模式）。

-- 1. 采购合同和质量协议：草稿 → 待签批 → 已生效 → 已终止，草稿可以作废
CREATE TABLE supplier_contract (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    contract_no    VARCHAR(40)  NOT NULL,
    -- 双方签署文本上的编号
    ext_no         VARCHAR(60),
    supplier_id    BIGINT       NOT NULL,
    -- PURCHASE 采购合同、QUALITY 质量协议
    kind           VARCHAR(10)  NOT NULL,
    title          VARCHAR(100) NOT NULL,
    signed_on      DATE         NOT NULL,
    valid_from     DATE         NOT NULL,
    -- 空的是没有约定结束日期
    valid_to       DATE,
    -- 覆盖哪些物料，只是文字，系统不核对
    scope_text     VARCHAR(500),
    status         VARCHAR(12)  NOT NULL,
    -- 签批时对照文本确认写明了的约定，逗号分隔：SPEC 物料验收标准、LIABILITY 双方质量责任
    terms          VARCHAR(40),
    created_by     VARCHAR(64)  NOT NULL,
    created_at     DATETIME     NOT NULL,
    submitted_by   VARCHAR(64),
    submitted_at   DATETIME,
    reject_note    VARCHAR(300),
    approved_by    VARCHAR(64),
    approved_at    DATETIME,
    ended_by       VARCHAR(64),
    ended_at       DATETIME,
    end_reason     VARCHAR(300),
    CONSTRAINT uk_supplier_contract_no UNIQUE (contract_no),
    CONSTRAINT fk_supplier_contract_partner FOREIGN KEY (supplier_id) REFERENCES partner (id)
);
CREATE INDEX idx_supplier_contract_status ON supplier_contract (status);

-- 2. 供应商的证照：主数据上的一份资质照旧，这里登记其余的，各管各的有效期。内容不改，换证另存一条
CREATE TABLE supplier_license (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    supplier_id    BIGINT       NOT NULL,
    license_type   VARCHAR(16)  NOT NULL,
    license_no     VARCHAR(100) NOT NULL,
    scope_text     VARCHAR(300),
    issued_on      DATE,
    -- 空的是长期有效
    expires_on     DATE,
    -- 下单必需：过期后不能下单
    required       BOOLEAN      NOT NULL,
    created_by     VARCHAR(64)  NOT NULL,
    created_at     DATETIME     NOT NULL,
    -- 换证后指向新的一条
    replaced_by_id BIGINT,
    voided_by      VARCHAR(64),
    voided_at      DATETIME,
    void_reason    VARCHAR(300),
    CONSTRAINT fk_supplier_license_partner FOREIGN KEY (supplier_id) REFERENCES partner (id),
    CONSTRAINT fk_supplier_license_next FOREIGN KEY (replaced_by_id) REFERENCES supplier_license (id)
);

-- 3. 供应商条件变化的评估
CREATE TABLE supplier_change (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    change_no      VARCHAR(40)   NOT NULL,
    supplier_id    BIGINT        NOT NULL,
    change_types   VARCHAR(120)  NOT NULL,
    source         VARCHAR(12)   NOT NULL,
    found_on       DATE          NOT NULL,
    description    VARCHAR(1000) NOT NULL,
    -- PENDING 待评估、NO_IMPACT 不影响供货、CORRECT 需要整改、REAUDIT 需要重新审核、CANCELLED 已撤回
    status         VARCHAR(12)   NOT NULL,
    created_by     VARCHAR(64)   NOT NULL,
    created_at     DATETIME      NOT NULL,
    opinion        VARCHAR(1000),
    capa_id        BIGINT,
    assessed_by    VARCHAR(64),
    assessed_at    DATETIME,
    cancel_reason  VARCHAR(300),
    cancelled_by   VARCHAR(64),
    cancelled_at   DATETIME,
    CONSTRAINT uk_supplier_change_no UNIQUE (change_no),
    CONSTRAINT fk_supplier_change_partner FOREIGN KEY (supplier_id) REFERENCES partner (id),
    CONSTRAINT fk_supplier_change_capa FOREIGN KEY (capa_id) REFERENCES capa (id)
);
CREATE INDEX idx_supplier_change_status ON supplier_change (status);

-- 4. 采购规则：没有有效采购合同的供应商能不能下单，默认只提醒
ALTER TABLE purchase_rule ADD COLUMN require_contract BOOLEAN NOT NULL DEFAULT FALSE;
