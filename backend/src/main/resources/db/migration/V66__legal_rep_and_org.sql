-- 法定代表人、代为履行全面管理的被委托人、关键环节的负责部门和职责，协助履职授权的法定代表人书面同意
-- （GMP 第四十七、四十九、五十条；检查要点委托生产版第 1、3、5 项；《企业落实化妆品质量安全主体责任监督管理规定》第五、六、十四、二十四条）。
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
CREATE TABLE legal_rep (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    rep_no        VARCHAR(40)   NOT NULL,
    title         VARCHAR(12)   NOT NULL,
    person_name   VARCHAR(60)   NOT NULL,
    username      VARCHAR(64),
    appointed_on  DATE          NOT NULL,
    note          VARCHAR(300),
    status        VARCHAR(12)   NOT NULL,
    -- 在任时为 'ACTIVE'，其余为空：唯一约束保证同一时间只有一位在任
    open_key      VARCHAR(10),
    ended_on      DATE,
    end_reason    VARCHAR(300),
    created_by    VARCHAR(64)   NOT NULL,
    created_at    DATETIME      NOT NULL,
    ended_by      VARCHAR(64),
    CONSTRAINT uk_legal_rep_no UNIQUE (rep_no),
    CONSTRAINT uk_legal_rep_open UNIQUE (open_key)
);

CREATE TABLE legal_rep_proxy (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    proxy_no       VARCHAR(40)   NOT NULL,
    legal_rep_id   BIGINT        NOT NULL,
    person_name    VARCHAR(60)   NOT NULL,
    username       VARCHAR(64),
    job_title      VARCHAR(60)   NOT NULL,
    duties         VARCHAR(500)  NOT NULL,
    powers         VARCHAR(500)  NOT NULL,
    signed_on      DATE          NOT NULL,
    valid_from     DATE          NOT NULL,
    valid_to       DATE,
    status         VARCHAR(12)   NOT NULL,
    -- 生效时为 'ACTIVE'：同一时间只有一位被委托人
    open_key       VARCHAR(10),
    created_by     VARCHAR(64)   NOT NULL,
    created_at     DATETIME      NOT NULL,
    revoked_by     VARCHAR(64),
    revoked_at     DATETIME,
    revoke_reason  VARCHAR(300),
    CONSTRAINT uk_legal_rep_proxy_no UNIQUE (proxy_no),
    CONSTRAINT uk_legal_rep_proxy_open UNIQUE (open_key),
    CONSTRAINT fk_legal_rep_proxy_rep FOREIGN KEY (legal_rep_id) REFERENCES legal_rep (id)
);
CREATE INDEX idx_legal_rep_proxy_rep ON legal_rep_proxy (legal_rep_id, status);

CREATE TABLE org_department (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    name             VARCHAR(60)    NOT NULL,
    functions        VARCHAR(120)   NOT NULL,
    head_username    VARCHAR(64)    NOT NULL,
    staff_usernames  VARCHAR(600),
    duties           VARCHAR(1000)  NOT NULL,
    active           BOOLEAN        NOT NULL DEFAULT TRUE,
    created_by       VARCHAR(64)    NOT NULL,
    created_at       DATETIME       NOT NULL,
    updated_by       VARCHAR(64),
    updated_at       DATETIME,
    CONSTRAINT uk_org_department_name UNIQUE (name)
);

-- 协助履职授权：法定代表人书面同意（第十四条）和被指定人员的资质、履职能力。V66 以前的授权为空，由质量安全负责人补登。
ALTER TABLE qso_delegation ADD COLUMN legal_rep_id BIGINT;
ALTER TABLE qso_delegation ADD COLUMN consent_on DATE;
ALTER TABLE qso_delegation ADD COLUMN consent_by VARCHAR(60);
ALTER TABLE qso_delegation ADD COLUMN consent_recorded_by VARCHAR(64);
ALTER TABLE qso_delegation ADD COLUMN delegate_qualification VARCHAR(300);
