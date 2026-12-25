-- 委托单的审批、变更留版本、受托厂接单和分批完工。语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
-- NONE 不用审批、PENDING 待审批、APPROVED 已审批、REJECTED 已退回。V96 以前的生产单都是 NONE
ALTER TABLE mfg_order ADD COLUMN approval_status VARCHAR(12) NOT NULL DEFAULT 'NONE';
ALTER TABLE mfg_order ADD COLUMN approval_reason VARCHAR(200);
ALTER TABLE mfg_order ADD COLUMN approved_by VARCHAR(64);
ALTER TABLE mfg_order ADD COLUMN approved_at DATETIME;
ALTER TABLE mfg_order ADD COLUMN approval_note VARCHAR(300);
-- 待审批期间最后改过这张单的人，不能审批
ALTER TABLE mfg_order ADD COLUMN edited_by VARCHAR(64);
-- 第几版：审批后每次变更加 1，受托厂要按新的一版重新确认
ALTER TABLE mfg_order ADD COLUMN revision_no INT NOT NULL DEFAULT 1;
ALTER TABLE mfg_order ADD COLUMN revised_at DATETIME;
-- 分批完工后不再生产、提前结束时的说明
ALTER TABLE mfg_order ADD COLUMN finish_note VARCHAR(300);
CREATE INDEX idx_mfg_order_approval ON mfg_order (approval_status);

-- 委托单计划数量达到多少要审批，空的是不审批
ALTER TABLE purchase_rule ADD COLUMN oem_approve_qty DECIMAL(18, 4);

-- 生产单变更：改数量、计划日期
CREATE TABLE mo_change (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    mo_id          BIGINT         NOT NULL,
    -- PENDING 待审批、APPLIED 已生效、REJECTED 已退回
    status         VARCHAR(12)    NOT NULL,
    old_qty        DECIMAL(18, 4) NOT NULL,
    new_qty        DECIMAL(18, 4) NOT NULL,
    old_date       DATE,
    new_date       DATE,
    reason         VARCHAR(300)   NOT NULL,
    requested_by   VARCHAR(64)    NOT NULL,
    requested_at   DATETIME       NOT NULL,
    decided_by     VARCHAR(64),
    decided_at     DATETIME,
    decision_note  VARCHAR(300),
    revision_no    INT,
    CONSTRAINT fk_mo_change_mo FOREIGN KEY (mo_id) REFERENCES mfg_order (id)
);
CREATE INDEX idx_mo_change_mo ON mo_change (mo_id);
CREATE INDEX idx_mo_change_status ON mo_change (status);

-- 受托厂对委托单每一版的回复：接单或提出异议，只增不改（异议的处理结果补在同一行）
CREATE TABLE mo_factory_reply (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    mo_id          BIGINT       NOT NULL,
    revision_no    INT          NOT NULL,
    -- CONFIRMED 接单、DISPUTED 提出异议
    reply          VARCHAR(12)  NOT NULL,
    note           VARCHAR(300),
    -- 不用门户的由品牌方登记，写明受托厂的确认人
    offline        BOOLEAN      NOT NULL DEFAULT FALSE,
    factory_person VARCHAR(64),
    created_by     VARCHAR(64)  NOT NULL,
    created_at     DATETIME     NOT NULL,
    handled_note   VARCHAR(300),
    handled_by     VARCHAR(64),
    handled_at     DATETIME,
    CONSTRAINT fk_mo_factory_reply_mo FOREIGN KEY (mo_id) REFERENCES mfg_order (id)
);
CREATE INDEX idx_mo_factory_reply_mo ON mo_factory_reply (mo_id);
-- V96 以前回传过进度的，算已经接单，不再逐张提醒
INSERT INTO mo_factory_reply (mo_id, revision_no, reply, note, created_by, created_at)
SELECT p.mo_id, 1, 'CONFIRMED', '以前回传过进度', MIN(p.created_by), MIN(p.created_at)
FROM oem_progress p WHERE p.stage <> 'NOTE' GROUP BY p.mo_id;

-- 每次完工入库一行：一张委托单可以分几批完工，每批一个成品批次
CREATE TABLE mo_output (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    mo_id          BIGINT         NOT NULL,
    seq_no         INT            NOT NULL,
    batch_id       BIGINT         NOT NULL,
    actual_qty     DECIMAL(18, 4) NOT NULL,
    received_qty   DECIMAL(18, 4) NOT NULL,
    received_note  VARCHAR(300),
    mfg_date_note  VARCHAR(300),
    created_by     VARCHAR(64),
    created_at     DATETIME       NOT NULL,
    CONSTRAINT uk_mo_output_batch UNIQUE (batch_id),
    CONSTRAINT uk_mo_output_seq UNIQUE (mo_id, seq_no),
    CONSTRAINT fk_mo_output_mo FOREIGN KEY (mo_id) REFERENCES mfg_order (id),
    CONSTRAINT fk_mo_output_batch FOREIGN KEY (batch_id) REFERENCES batch (id)
);
CREATE INDEX idx_mo_output_created ON mo_output (created_at);
INSERT INTO mo_output (mo_id, seq_no, batch_id, actual_qty, received_qty, received_note, mfg_date_note, created_at)
SELECT m.id, 1, m.out_batch_id, COALESCE(m.actual_qty, m.received_qty, 0), COALESCE(m.received_qty, m.actual_qty, 0),
       m.received_note, m.mfg_date_note, COALESCE(m.completed_at, m.created_at)
FROM mfg_order m WHERE m.out_batch_id IS NOT NULL;

-- 受托厂申报对应哪一批；还有后续批次的，品牌方按分批完工登记
ALTER TABLE oem_report ADD COLUMN batch_id BIGINT;
ALTER TABLE oem_report ADD COLUMN more_batches BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE oem_report SET batch_id = (SELECT m.out_batch_id FROM mfg_order m WHERE m.id = oem_report.mo_id) WHERE status = 'ACCEPTED';
-- LEFT 留厂余料、USED 分批完工时这一批用掉的
ALTER TABLE oem_report_leftover ADD COLUMN kind VARCHAR(8) NOT NULL DEFAULT 'LEFT';

-- 到仓运输记录改为按完工批次登记：单据由委托单换成这张单的那一次完工
UPDATE transport_doc SET doc_id = (SELECT o.id FROM mo_output o WHERE o.mo_id = transport_doc.doc_id)
WHERE doc_type = 'MO' AND EXISTS (SELECT 1 FROM mo_output o WHERE o.mo_id = transport_doc.doc_id);
UPDATE transport_doc SET dup_key = CONCAT('X:', doc_id) WHERE doc_type = 'MO' AND dup_key IS NOT NULL;
UPDATE transport_doc SET dup_key = CONCAT('MO:', doc_id) WHERE doc_type = 'MO' AND dup_key IS NOT NULL;
