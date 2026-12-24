-- 放行凭据、合同条款和受托厂审核记录（《化妆品生产质量管理规范》第五十一、五十二、五十五、五十七、六十三条；
-- 检查要点委托生产版第 6、8、13、18、24 项）。语法同时兼容 MySQL 8 与 H2（MySQL 模式）。

-- 1. 上市放行时质量安全负责人看过的出厂检验报告文件：挂在成品批次或它的委托单上的附件。只增不改，存文件名和 SHA-256 快照
CREATE TABLE release_file (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    decision_id    BIGINT        NOT NULL,
    attachment_id  BIGINT        NOT NULL,
    file_name      VARCHAR(255)  NOT NULL,
    sha256         VARCHAR(64)   NOT NULL,
    CONSTRAINT uk_release_file UNIQUE (decision_id, attachment_id),
    CONSTRAINT fk_release_file_decision FOREIGN KEY (decision_id) REFERENCES quality_decision (id),
    CONSTRAINT fk_release_file_attachment FOREIGN KEY (attachment_id) REFERENCES attachment (id)
);
-- 委托生产批次放行时选了几份报告；自产、期初和 V91 以前的放行为空
ALTER TABLE quality_decision ADD COLUMN report_file_count INT;

-- 2. 合同：委托方提供物料时，进货查验记录由谁保存（BRAND 委托方、OEM 受托方、BOTH 双方各存一份）
ALTER TABLE oem_contract ADD COLUMN record_keeper VARCHAR(10);
-- 签批以后补充确认约定事项（V91 新增三项，或签了补充协议）：最近一次的说明、确认人和时间，历次在审计日志里
ALTER TABLE oem_contract ADD COLUMN supplement_note VARCHAR(300);
ALTER TABLE oem_contract ADD COLUMN supplement_by VARCHAR(64);
ALTER TABLE oem_contract ADD COLUMN supplement_at DATETIME;

-- 3. 停产通知：不用门户的受托厂由质量部门登记线下通知。PORTAL 门户确认，PHONE 电话、WRITTEN 书面或邮件、ON_SITE 当面由质量部门登记
ALTER TABLE recall_stop_ack ADD COLUMN method VARCHAR(10) DEFAULT 'PORTAL' NOT NULL;
ALTER TABLE recall_stop_ack ADD COLUMN receiver VARCHAR(100);
ALTER TABLE recall_stop_ack ADD COLUMN notified_at DATETIME;

-- 4. 受托厂审核分开记质量管理体系运行和实际生产能力，存审核当时的许可证。供应商和 V91 以前的审核为空
ALTER TABLE supplier_audit ADD COLUMN system_result VARCHAR(12);
ALTER TABLE supplier_audit ADD COLUMN system_note VARCHAR(500);
ALTER TABLE supplier_audit ADD COLUMN capacity_result VARCHAR(12);
ALTER TABLE supplier_audit ADD COLUMN capacity_note VARCHAR(500);
ALTER TABLE supplier_audit ADD COLUMN license_no VARCHAR(100);
ALTER TABLE supplier_audit ADD COLUMN license_expiry DATE;
