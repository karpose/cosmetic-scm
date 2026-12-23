-- 从业人员健康和培训档案（GMP 第十条、第十一条；检查要点委托生产版第 11 项第 4 点；主体责任规定第二十一、二十二条）
CREATE TABLE staff_member (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    staff_no          VARCHAR(32)  NOT NULL,
    name              VARCHAR(60)  NOT NULL,
    username          VARCHAR(64),                       -- 对应的系统账号，没有账号的留空
    department_id     BIGINT,
    post_name         VARCHAR(60)  NOT NULL,
    direct_production BOOLEAN      NOT NULL,              -- 直接从事化妆品生产活动，上岗前和每年要健康检查，由质量部认定
    hired_on          DATE         NOT NULL,
    post_since        DATE         NOT NULL,              -- 现岗位的上岗日期，调岗时更新
    left_on           DATE,
    leave_reason      VARCHAR(300),
    created_by        VARCHAR(64)  NOT NULL,
    created_at        DATETIME     NOT NULL,
    updated_by        VARCHAR(64),
    updated_at        DATETIME,
    CONSTRAINT uk_staff_no UNIQUE (staff_no),
    CONSTRAINT uk_staff_username UNIQUE (username),
    CONSTRAINT fk_staff_department FOREIGN KEY (department_id) REFERENCES org_department (id)
);

-- 健康检查只记结论，不记病名
CREATE TABLE staff_health_check (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    staff_id     BIGINT       NOT NULL,
    checked_on   DATE         NOT NULL,
    valid_until  DATE         NOT NULL,
    institution  VARCHAR(100) NOT NULL,
    cert_no      VARCHAR(60),
    fit          BOOLEAN      NOT NULL,
    handling     VARCHAR(500),
    created_by   VARCHAR(64)  NOT NULL,
    created_at   DATETIME     NOT NULL,
    dup_key      VARCHAR(40),                            -- 人员 id/检查日期，作废后置空
    void_reason  VARCHAR(500),
    voided_by    VARCHAR(64),
    voided_at    DATETIME,
    CONSTRAINT uk_staff_health_dup UNIQUE (dup_key),
    CONSTRAINT fk_staff_health_staff FOREIGN KEY (staff_id) REFERENCES staff_member (id)
);
CREATE INDEX ix_staff_health_on ON staff_health_check (checked_on, id);

CREATE TABLE training_plan (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    plan_year     INT          NOT NULL,
    version_no    INT          NOT NULL,
    status        VARCHAR(12)  NOT NULL,
    note          VARCHAR(500),                          -- 退回意见或调整原因
    created_by    VARCHAR(64)  NOT NULL,
    created_at    DATETIME     NOT NULL,
    submitted_by  VARCHAR(64),
    submitted_at  DATETIME,
    approved_by   VARCHAR(64),
    approved_at   DATETIME,
    CONSTRAINT uk_training_plan_year UNIQUE (plan_year)
);

CREATE TABLE training_plan_item (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    plan_id    BIGINT       NOT NULL,
    kind       VARCHAR(12)  NOT NULL,
    category   VARCHAR(12)  NOT NULL,
    topic      VARCHAR(100) NOT NULL,
    audience   VARCHAR(200) NOT NULL,
    due_on     DATE,                                     -- 年度培训的计划完成日期；入职培训随时做，留空
    hours      DECIMAL(5,1) NOT NULL,
    CONSTRAINT fk_training_item_plan FOREIGN KEY (plan_id) REFERENCES training_plan (id)
);

CREATE TABLE training_session (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_no    VARCHAR(32)   NOT NULL,
    plan_item_id  BIGINT,
    kind          VARCHAR(12)   NOT NULL,
    category      VARCHAR(12)   NOT NULL,
    topic         VARCHAR(100)  NOT NULL,
    content       VARCHAR(1000) NOT NULL,
    method        VARCHAR(12)   NOT NULL,
    trained_on    DATE          NOT NULL,
    hours         DECIMAL(5,1)  NOT NULL,
    trainer       VARCHAR(100)  NOT NULL,
    assess_method VARCHAR(100),
    target_post   VARCHAR(60),                           -- 入职、调岗培训对应的岗位
    created_by    VARCHAR(64)   NOT NULL,
    created_at    DATETIME      NOT NULL,
    void_reason   VARCHAR(500),
    voided_by     VARCHAR(64),
    voided_at     DATETIME,
    CONSTRAINT uk_training_session_no UNIQUE (session_no),
    CONSTRAINT fk_training_session_item FOREIGN KEY (plan_item_id) REFERENCES training_plan_item (id)
);
CREATE INDEX ix_training_session_on ON training_session (trained_on, id);

CREATE TABLE training_attendee (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id  BIGINT      NOT NULL,
    staff_id    BIGINT      NOT NULL,
    staff_name  VARCHAR(60) NOT NULL,
    post_name   VARCHAR(60) NOT NULL,
    passed      BOOLEAN,                                 -- 空：没有考核
    score       VARCHAR(60),
    CONSTRAINT uk_training_attendee UNIQUE (session_id, staff_id),
    CONSTRAINT fk_training_attendee_session FOREIGN KEY (session_id) REFERENCES training_session (id),
    CONSTRAINT fk_training_attendee_staff FOREIGN KEY (staff_id) REFERENCES staff_member (id)
);

-- 企业对质量安全负责人的考核评估（主体责任规定第二十一条）
CREATE TABLE qso_evaluation (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    eval_no        VARCHAR(32)   NOT NULL,
    appointment_id BIGINT        NOT NULL,
    qso_name       VARCHAR(60)   NOT NULL,
    evaluated_on   DATE          NOT NULL,
    evaluator      VARCHAR(60)   NOT NULL,
    ability        VARCHAR(1000) NOT NULL,
    performance    VARCHAR(1000) NOT NULL,
    training_hours DECIMAL(7,1)  NOT NULL,               -- 登记时当年累计学时，快照
    qualified      BOOLEAN       NOT NULL,
    measures       VARCHAR(500),
    created_by     VARCHAR(64)   NOT NULL,
    created_at     DATETIME      NOT NULL,
    void_reason    VARCHAR(500),
    voided_by      VARCHAR(64),
    voided_at      DATETIME,
    CONSTRAINT uk_qso_evaluation_no UNIQUE (eval_no),
    CONSTRAINT fk_qso_evaluation_appointment FOREIGN KEY (appointment_id) REFERENCES qso_appointment (id)
);
CREATE INDEX ix_qso_evaluation_on ON qso_evaluation (evaluated_on, id);
