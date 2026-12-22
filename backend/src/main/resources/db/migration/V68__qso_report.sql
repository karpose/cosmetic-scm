-- 质量安全负责人定期向法定代表人书面报告质量管理体系运行情况（GMP 第七条、第五十条；检查要点委托生产版第 4 项第 3 点）
CREATE TABLE qso_report (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    report_no       VARCHAR(32)   NOT NULL,
    appointment_id  BIGINT        NOT NULL,
    qso_name        VARCHAR(60)   NOT NULL,
    period_from     DATE          NOT NULL,
    period_to       DATE          NOT NULL,
    report_on       DATE          NOT NULL,
    system_facts    VARCHAR(1000) NOT NULL,          -- 提交时系统按报告期统计的数字，快照
    operation       VARCHAR(2000) NOT NULL,          -- 体系运行情况
    problems        VARCHAR(2000) NOT NULL,          -- 发现的问题和风险，没有写“无”
    dept_assessment VARCHAR(2000),                   -- 各部门落实质量安全责任制的评估（主体责任规定第十三条）
    suggestions     VARCHAR(2000),                   -- 意见建议（主体责任规定第二十四条要求存档）
    submitted_by    VARCHAR(64)   NOT NULL,
    submitted_at    DATETIME      NOT NULL,
    received_on     DATE,
    receiver_title  VARCHAR(20),
    receiver_name   VARCHAR(60),
    receiver_opinion VARCHAR(500),
    receipt_online  BOOLEAN,                         -- TRUE 本人在系统里签收，FALSE 按签字的纸质报告登记
    received_by     VARCHAR(64),
    received_at     DATETIME,
    void_reason     VARCHAR(500),
    voided_by       VARCHAR(64),
    voided_at       DATETIME,
    CONSTRAINT uk_qso_report_no UNIQUE (report_no),
    CONSTRAINT fk_qso_report_appointment FOREIGN KEY (appointment_id) REFERENCES qso_appointment (id)
);
CREATE INDEX ix_qso_report_on ON qso_report (report_on, id);
