-- 部门落实质量安全责任制的定期评估（《企业落实化妆品质量安全主体责任监督管理规定》第十二条），评估结果报告法定代表人
CREATE TABLE dept_assessment (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    assess_no        VARCHAR(40)   NOT NULL,
    appointment_id   BIGINT        NOT NULL,
    qso_name         VARCHAR(60)   NOT NULL,
    period_from      DATE          NOT NULL,
    period_to        DATE          NOT NULL,
    assessed_on      DATE          NOT NULL,
    summary          VARCHAR(2000) NOT NULL,          -- 总体评价和建议
    submitted_by     VARCHAR(64)   NOT NULL,
    submitted_at     DATETIME      NOT NULL,
    received_on      DATE,
    receiver_title   VARCHAR(20),
    receiver_name    VARCHAR(60),
    receiver_opinion VARCHAR(500),
    receipt_online   BOOLEAN,                         -- TRUE 本人在系统里签收，FALSE 按签字的纸质报告登记
    received_by      VARCHAR(64),
    received_at      DATETIME,
    void_reason      VARCHAR(500),
    voided_by        VARCHAR(64),
    voided_at        DATETIME,
    CONSTRAINT uk_dept_assessment_no UNIQUE (assess_no),
    CONSTRAINT fk_dept_assessment_app FOREIGN KEY (appointment_id) REFERENCES qso_appointment (id)
);
CREATE INDEX ix_dept_assessment_on ON dept_assessment (assessed_on, id);

-- 每个在用部门一行，部门名称、负责人和职责是评估时的快照
CREATE TABLE dept_assessment_line (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    assessment_id  BIGINT        NOT NULL,
    department_id  BIGINT        NOT NULL,
    dept_name      VARCHAR(100)  NOT NULL,
    head_name      VARCHAR(100),
    duties         VARCHAR(1000) NOT NULL,
    result         VARCHAR(10)   NOT NULL,            -- DONE 落实、PARTIAL 部分落实、NOT_DONE 没有落实
    risks          VARCHAR(1000) NOT NULL,            -- 部门识别的风险和存在的问题，没有写“无”
    measures       VARCHAR(1000),                     -- 整改措施和期限，没有完全落实的必填
    CONSTRAINT uk_dept_assessment_line UNIQUE (assessment_id, department_id),
    CONSTRAINT fk_dept_assessment_line_a FOREIGN KEY (assessment_id) REFERENCES dept_assessment (id),
    CONSTRAINT fk_dept_assessment_line_d FOREIGN KEY (department_id) REFERENCES org_department (id)
);

-- 年度自查报告（第二十条）：产品质量安全评价；签批后报告法定代表人，并反馈质量安全相关部门。V77 以前的自查为空，不追溯
ALTER TABLE gmp_self_check ADD COLUMN quality_evaluation VARCHAR(1000);
ALTER TABLE gmp_self_check ADD COLUMN received_on DATE;
ALTER TABLE gmp_self_check ADD COLUMN receiver_title VARCHAR(20);
ALTER TABLE gmp_self_check ADD COLUMN receiver_name VARCHAR(60);
ALTER TABLE gmp_self_check ADD COLUMN receiver_opinion VARCHAR(500);
ALTER TABLE gmp_self_check ADD COLUMN receipt_online BOOLEAN;
ALTER TABLE gmp_self_check ADD COLUMN received_by VARCHAR(64);
ALTER TABLE gmp_self_check ADD COLUMN received_at DATETIME;
ALTER TABLE gmp_self_check ADD COLUMN feedback_on DATE;
ALTER TABLE gmp_self_check ADD COLUMN feedback_note VARCHAR(500);
ALTER TABLE gmp_self_check ADD COLUMN feedback_by VARCHAR(64);
ALTER TABLE gmp_self_check ADD COLUMN feedback_at DATETIME;
