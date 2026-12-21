-- 召回补齐（《化妆品生产质量管理规范》第六十三条；检查要点委托生产版第 24 项）：
-- 1. 召回记录要有“向监管部门报告情况”：因产品质量问题实施的召回和处理情况，要向所在地省级药品监督管理部门报告。
--    报告可以登记多次（召回计划、进展、总结），只增不改。
-- 2. 可能危害人体健康时要立即停止生产：发起召回时可选停止生产，召回进行中同一成品不能新建生产单、不能发料和补料，
--    受托厂在门户确认收到停产通知；质量安全负责人评估后可签批解除停产，召回关闭后停产自然结束。
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
ALTER TABLE recall ADD COLUMN item_id BIGINT;
UPDATE recall SET item_id = (SELECT b.item_id FROM batch b WHERE b.id = recall.batch_id);
-- 是否因产品质量问题召回（V64 以前的召回都按是）
ALTER TABLE recall ADD COLUMN quality_issue BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE recall ADD COLUMN stop_production BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE recall ADD COLUMN stop_lifted_at DATETIME;
ALTER TABLE recall ADD COLUMN stop_lifted_by VARCHAR(64);
ALTER TABLE recall ADD COLUMN stop_lift_reason VARCHAR(300);
CREATE INDEX idx_recall_item_status ON recall (item_id, status);

CREATE TABLE recall_report (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    recall_id   BIGINT        NOT NULL,
    -- PLAN 召回计划（启动）、PROGRESS 进展、SUMMARY 召回总结（处理情况）
    kind        VARCHAR(12)   NOT NULL,
    report_date DATE          NOT NULL,
    authority   VARCHAR(100)  NOT NULL,
    report_ref  VARCHAR(100),
    note        VARCHAR(500),
    created_by  VARCHAR(64)   NOT NULL,
    created_at  DATETIME      NOT NULL,
    CONSTRAINT fk_recall_report_recall FOREIGN KEY (recall_id) REFERENCES recall (id)
);
CREATE INDEX idx_recall_report_recall ON recall_report (recall_id);

-- 受托厂确认收到停产通知：每次召回每张委托单一条
CREATE TABLE recall_stop_ack (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    recall_id  BIGINT        NOT NULL,
    mo_id      BIGINT        NOT NULL,
    factory_id BIGINT        NOT NULL,
    note       VARCHAR(300),
    acked_by   VARCHAR(64)   NOT NULL,
    acked_at   DATETIME      NOT NULL,
    CONSTRAINT uk_recall_stop_ack UNIQUE (recall_id, mo_id),
    CONSTRAINT fk_recall_stop_ack_recall FOREIGN KEY (recall_id) REFERENCES recall (id),
    CONSTRAINT fk_recall_stop_ack_mo FOREIGN KEY (mo_id) REFERENCES mfg_order (id)
);
