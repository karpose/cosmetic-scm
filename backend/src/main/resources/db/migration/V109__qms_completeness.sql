-- V109: QMS 质量与合规模块完整性增强
-- 1) 检验放行 OOS 实验室调查流程与放行后复检类型
-- 2) 重大质量安全风险即时报告与法定代表人决策闭环
-- 3) 偏差/CAPA 完善：作废、调查人/时间、多批次关联、期限延期、CAPA 关联系统账号
-- 4) 投诉作废、召回分级/时限/多批次扩展
-- 5) 变更控制扩展联动（受控文件/质量标准/工艺路线/往来单位）与受控文件会签/人员分发
-- 6) 留样双人监销（申请→监销确认）与移库/归还
-- 7) 设备预防性维护（PM）/维修/清洁消毒台账
-- 8) 供应商年度审核计划
-- 9) 记录管理：审计日志定期审阅台账
-- 10) QMS 在线管控策略表（qms_policy）
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。

ALTER TABLE batch_inspection ADD COLUMN inspect_kind VARCHAR(16) NOT NULL DEFAULT 'ROUTINE';

CREATE TABLE oos_investigation (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    oos_no             VARCHAR(32)   NOT NULL,
    inspection_id      BIGINT        NOT NULL,
    batch_id           BIGINT        NOT NULL,
    item_id            BIGINT        NOT NULL,
    phase              VARCHAR(16)   NOT NULL,
    status             VARCHAR(24)   NOT NULL,
    lab_error_found    BOOLEAN,
    lab_root_cause     VARCHAR(1000),
    retest_plan        VARCHAR(1000),
    retest_approved_by VARCHAR(64),
    retest_approved_at DATETIME,
    retest_result      VARCHAR(500),
    phase2_cause       VARCHAR(1000),
    deviation_id       BIGINT,
    conclusion         VARCHAR(1000),
    closed_by          VARCHAR(64),
    closed_at          DATETIME,
    created_by         VARCHAR(64)   NOT NULL,
    created_at         DATETIME      NOT NULL,
    CONSTRAINT uk_oos_no UNIQUE (oos_no),
    CONSTRAINT fk_oos_inspection FOREIGN KEY (inspection_id) REFERENCES batch_inspection (id),
    CONSTRAINT fk_oos_batch FOREIGN KEY (batch_id) REFERENCES batch (id),
    CONSTRAINT fk_oos_item FOREIGN KEY (item_id) REFERENCES item (id),
    CONSTRAINT fk_oos_deviation FOREIGN KEY (deviation_id) REFERENCES deviation (id)
);
CREATE INDEX idx_oos_batch ON oos_investigation (batch_id, status);

CREATE TABLE major_risk_report (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    report_no        VARCHAR(32)   NOT NULL,
    risk_source      VARCHAR(32)   NOT NULL,
    source_no        VARCHAR(60),
    batch_id         BIGINT,
    title            VARCHAR(200)  NOT NULL,
    risk_summary     VARCHAR(2000) NOT NULL,
    suggested_action VARCHAR(1000) NOT NULL,
    stop_suggested   BOOLEAN       NOT NULL DEFAULT FALSE,
    status           VARCHAR(16)   NOT NULL,
    reported_by      VARCHAR(64)   NOT NULL,
    reported_at      DATETIME      NOT NULL,
    decision_by      VARCHAR(64),
    decision_title   VARCHAR(40),
    decision_opinion VARCHAR(1000),
    stop_approved    BOOLEAN,
    decided_at       DATETIME,
    closed_by        VARCHAR(64),
    closed_at        DATETIME,
    CONSTRAINT uk_major_risk_no UNIQUE (report_no),
    CONSTRAINT fk_major_risk_batch FOREIGN KEY (batch_id) REFERENCES batch (id)
);
CREATE INDEX idx_major_risk_status ON major_risk_report (status, reported_at);

ALTER TABLE deviation ADD COLUMN investigated_by VARCHAR(64);
ALTER TABLE deviation ADD COLUMN investigated_at DATETIME;
ALTER TABLE deviation ADD COLUMN void_reason VARCHAR(500);
ALTER TABLE deviation ADD COLUMN voided_by VARCHAR(64);
ALTER TABLE deviation ADD COLUMN voided_at DATETIME;
ALTER TABLE deviation ADD COLUMN extra_batch_nos VARCHAR(500);
ALTER TABLE deviation ADD COLUMN extension_count INT NOT NULL DEFAULT 0;
ALTER TABLE deviation ADD COLUMN extension_note VARCHAR(500);

ALTER TABLE capa ADD COLUMN owner_username VARCHAR(64);
ALTER TABLE capa ADD COLUMN extension_count INT NOT NULL DEFAULT 0;
ALTER TABLE capa ADD COLUMN extension_note VARCHAR(500);

ALTER TABLE complaint ADD COLUMN void_reason VARCHAR(500);
ALTER TABLE complaint ADD COLUMN voided_by VARCHAR(64);
ALTER TABLE complaint ADD COLUMN voided_at DATETIME;

ALTER TABLE recall ADD COLUMN recall_level VARCHAR(16);
ALTER TABLE recall ADD COLUMN extra_batch_nos VARCHAR(500);
ALTER TABLE recall ADD COLUMN report_deadline DATE;

ALTER TABLE change_request ADD COLUMN linked_doc_id BIGINT;
ALTER TABLE change_request ADD COLUMN linked_spec_id BIGINT;
ALTER TABLE change_request ADD COLUMN linked_routing_id BIGINT;
ALTER TABLE change_request ADD COLUMN linked_partner_id BIGINT;

ALTER TABLE controlled_doc ADD COLUMN target_dept_ids VARCHAR(200);
ALTER TABLE controlled_doc ADD COLUMN target_usernames VARCHAR(500);

ALTER TABLE doc_revision ADD COLUMN reviewed_by VARCHAR(64);
ALTER TABLE doc_revision ADD COLUMN reviewed_at DATETIME;
ALTER TABLE doc_revision ADD COLUMN review_note VARCHAR(500);

ALTER TABLE retain_sample ADD COLUMN destroy_requested_by VARCHAR(64);
ALTER TABLE retain_sample ADD COLUMN destroy_requested_at DATETIME;
ALTER TABLE retain_sample ADD COLUMN destroy_reason VARCHAR(300);
ALTER TABLE retain_sample ADD COLUMN destroy_witness VARCHAR(64);

CREATE TABLE equipment_maintenance (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    equipment_id BIGINT        NOT NULL,
    kind         VARCHAR(16)   NOT NULL,
    record_date  DATE          NOT NULL,
    next_due     DATE,
    content      VARCHAR(1000) NOT NULL,
    result       VARCHAR(200)  NOT NULL,
    performer    VARCHAR(64)   NOT NULL,
    verified_by  VARCHAR(64),
    created_by   VARCHAR(64)   NOT NULL,
    created_at   DATETIME      NOT NULL,
    CONSTRAINT fk_equip_maint_eq FOREIGN KEY (equipment_id) REFERENCES equipment (id)
);
CREATE INDEX idx_equip_maint_eq ON equipment_maintenance (equipment_id, record_date);

CREATE TABLE supplier_audit_plan (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    plan_year     INT           NOT NULL,
    partner_id    BIGINT        NOT NULL,
    audit_type    VARCHAR(20)   NOT NULL,
    planned_month INT           NOT NULL,
    status        VARCHAR(16)   NOT NULL,
    audit_id      BIGINT,
    note          VARCHAR(500),
    created_by    VARCHAR(64)   NOT NULL,
    created_at    DATETIME      NOT NULL,
    CONSTRAINT fk_audit_plan_partner FOREIGN KEY (partner_id) REFERENCES partner (id),
    CONSTRAINT fk_audit_plan_audit FOREIGN KEY (audit_id) REFERENCES supplier_audit (id)
);
CREATE INDEX idx_audit_plan_year ON supplier_audit_plan (plan_year, status);

CREATE TABLE audit_log_review (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    review_date    DATE          NOT NULL,
    period_from    DATE          NOT NULL,
    period_to      DATE          NOT NULL,
    abnormal_found BOOLEAN       NOT NULL DEFAULT FALSE,
    findings       VARCHAR(2000),
    resolution     VARCHAR(2000) NOT NULL,
    reviewer       VARCHAR(64)   NOT NULL,
    created_at     DATETIME      NOT NULL
);
CREATE INDEX idx_audit_log_review_date ON audit_log_review (review_date);

CREATE TABLE qms_policy (
    policy_code VARCHAR(64) PRIMARY KEY,
    enforced    BOOLEAN      NOT NULL DEFAULT FALSE,
    request_id  VARCHAR(64),
    proposed    BOOLEAN,
    reason      VARCHAR(500),
    proposed_by VARCHAR(64),
    proposed_at DATETIME,
    reviewed_by VARCHAR(64),
    reviewed_at DATETIME,
    outcome     VARCHAR(16)
);

INSERT INTO qms_policy (policy_code, enforced) VALUES
    ('OEM_REQUIRE_QSO_REVIEW', FALSE),
    ('LABEL_REQUIRE_CHECK', FALSE),
    ('OEM_REQUIRE_CONTRACT', FALSE),
    ('OEM_REQUIRE_SPEC_ACK', FALSE),
    ('COMPLIANCE_REQUIRE_DOCS', FALSE),
    ('COMPLIANCE_REQUIRE_CONSISTENCY', FALSE),
    ('QSO_ENFORCE_AUTHORITY', TRUE);
