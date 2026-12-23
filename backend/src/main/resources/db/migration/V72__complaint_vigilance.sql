-- 投诉处理人、调查和评价，不良反应监测人员和监测记录，有因启动自查
-- （GMP 第六十一、六十二条；《化妆品不良反应监测管理办法》第十三、二十三、二十四、二十六条；主体责任规定第十九条）

-- 指定的投诉处理人、不良反应监测人员。只增不改，卸任写日期和原因
CREATE TABLE vigilance_staff (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    duty          VARCHAR(12)  NOT NULL,                  -- COMPLAINT 投诉处理 / ADVERSE 不良反应监测
    username      VARCHAR(64)  NOT NULL,
    person_name   VARCHAR(64)  NOT NULL,                  -- 指定时的姓名快照
    qualification VARCHAR(500) NOT NULL,                  -- 具备的知识和培训情况
    started_on    DATE         NOT NULL,
    created_by    VARCHAR(64)  NOT NULL,
    created_at    DATETIME     NOT NULL,
    ended_on      DATE,
    end_reason    VARCHAR(300),
    ended_by      VARCHAR(64),
    ended_at      DATETIME,
    open_key      VARCHAR(80),                            -- 职责/账号，卸任后置空
    CONSTRAINT uk_vigilance_staff_open UNIQUE (open_key)
);

-- 有因启动自查
CREATE TABLE cause_check (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    check_no          VARCHAR(40)   NOT NULL,
    cause             VARCHAR(12)   NOT NULL,             -- SAMPLING 抽检不合格 / ADVERSE 严重或较大社会影响的不良反应 / OTHER
    happened_on       DATE          NOT NULL,             -- 获知日期
    cause_ref         VARCHAR(100),                       -- 检验报告编号等
    reason            VARCHAR(1000) NOT NULL,
    item_id           BIGINT,
    batch_id          BIGINT,
    controls          VARCHAR(1000) NOT NULL,             -- 已采取的风险控制措施
    plan              VARCHAR(2000),                      -- 自查方案
    aspects           VARCHAR(100),                       -- 查过的方面，逗号分隔
    problems          VARCHAR(2000),                      -- 发现的问题和原因
    assessment        VARCHAR(2000),                      -- 产品质量安全评价
    measures          VARCHAR(2000),                      -- 整改措施
    status            VARCHAR(12)   NOT NULL,             -- OPEN / SUBMITTED / APPROVED / CLOSED / CANCELLED
    created_by        VARCHAR(64)   NOT NULL,
    created_at        DATETIME      NOT NULL,
    submitted_by      VARCHAR(64),
    submitted_at      DATETIME,
    reject_note       VARCHAR(300),
    approved_by       VARCHAR(64),
    approved_at       DATETIME,
    rep_reported_on   DATE,                               -- 报告法定代表人的日期
    rep_name          VARCHAR(60),
    feedback          VARCHAR(500),                       -- 反馈给哪些部门
    rep_recorded_by   VARCHAR(64),
    authority_on      DATE,                               -- 报送监测机构和药监部门的日期
    authority         VARCHAR(200),
    authority_ref     VARCHAR(100),
    authority_by      VARCHAR(64),
    system_assessment VARCHAR(1000),                      -- 整改完成后对质量管理体系的评估
    closed_by         VARCHAR(64),
    closed_at         DATETIME,
    cancel_reason     VARCHAR(300),
    cancelled_by      VARCHAR(64),
    cancelled_at      DATETIME,
    CONSTRAINT uk_cause_check_no UNIQUE (check_no),
    CONSTRAINT fk_cause_check_item FOREIGN KEY (item_id) REFERENCES item (id),
    CONSTRAINT fk_cause_check_batch FOREIGN KEY (batch_id) REFERENCES batch (id)
);
CREATE INDEX ix_cause_check_status ON cause_check (status);

-- 处理人、调查、评价
ALTER TABLE complaint ADD COLUMN handler VARCHAR(64);
ALTER TABLE complaint ADD COLUMN investigation VARCHAR(2000);
ALTER TABLE complaint ADD COLUMN investigated_by VARCHAR(64);
ALTER TABLE complaint ADD COLUMN investigated_at DATETIME;
ALTER TABLE complaint ADD COLUMN relation VARCHAR(12);                    -- 和产品质量的关系 RELATED / POSSIBLE / UNRELATED / UNKNOWN
ALTER TABLE complaint ADD COLUMN evaluation VARCHAR(1000);
ALTER TABLE complaint ADD COLUMN evaluated_by VARCHAR(64);
ALTER TABLE complaint ADD COLUMN evaluated_at DATETIME;
-- 不良反应监测记录（第二十四条）
ALTER TABLE complaint ADD COLUMN affected_person VARCHAR(100);
ALTER TABLE complaint ADD COLUMN symptoms VARCHAR(500);
ALTER TABLE complaint ADD COLUMN occurred_on DATE;
ALTER TABLE complaint ADD COLUMN used_from DATE;
ALTER TABLE complaint ADD COLUMN used_to DATE;
ALTER TABLE complaint ADD COLUMN medical VARCHAR(500);
ALTER TABLE complaint ADD COLUMN report_due DATE;                         -- 登记上报时的截止日，之后改严重程度不影响是否迟报
ALTER TABLE complaint ADD COLUMN cause_check_id BIGINT;
ALTER TABLE complaint ADD CONSTRAINT fk_cp_cause_check FOREIGN KEY (cause_check_id) REFERENCES cause_check (id);
