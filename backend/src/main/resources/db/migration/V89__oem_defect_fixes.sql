-- 整批在工厂报废的生产单：状态 SCRAPPED，记原因、签批人和时间
ALTER TABLE mfg_order ADD COLUMN scrap_reason VARCHAR(300);
ALTER TABLE mfg_order ADD COLUMN scrapped_by VARCHAR(64);
ALTER TABLE mfg_order ADD COLUMN scrapped_at DATETIME;
-- 生产日期早于发料日期时的说明
ALTER TABLE mfg_order ADD COLUMN mfg_date_note VARCHAR(300);
-- 加工费的基准：最近一次录入、调低或签批同意的加工费，之后改到超过它要另一个人签批。已有的单以现在的加工费为基准
ALTER TABLE mfg_order ADD COLUMN processing_base_fee DECIMAL(18, 4);
UPDATE mfg_order SET processing_base_fee = processing_unit_fee WHERE processing_unit_fee IS NOT NULL;

-- 受托厂申报的生产日期说明；品牌方完工登记和申报不一致的地方、原因
ALTER TABLE oem_report ADD COLUMN mfg_date_note VARCHAR(300);
ALTER TABLE oem_report ADD COLUMN accept_diff VARCHAR(1000);
ALTER TABLE oem_report ADD COLUMN accept_note VARCHAR(300);

-- 上市放行当时生产方的问题（不在合格名录、许可证过期、已停止委托），没有问题的留空
ALTER TABLE quality_decision ADD COLUMN factory_note VARCHAR(300);

-- 委外加工费改价申请：改后高于基准时，另一个人签批后才写到委托单上
CREATE TABLE mo_fee_change (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    mo_id          BIGINT         NOT NULL,
    -- PENDING 待签批、APPROVED 已同意、REJECTED 已退回
    status         VARCHAR(12)    NOT NULL,
    -- 申请时的加工费和基准，签批人据此判断
    old_fee        DECIMAL(18, 4),
    old_tax_rate   DECIMAL(5, 2),
    base_fee       DECIMAL(18, 4) NOT NULL,
    unit_fee       DECIMAL(18, 4) NOT NULL,
    tax_rate       DECIMAL(5, 2)  NOT NULL,
    reason         VARCHAR(300)   NOT NULL,
    requested_by   VARCHAR(64)    NOT NULL,
    requested_at   DATETIME       NOT NULL,
    decided_by     VARCHAR(64),
    decided_at     DATETIME,
    decision_note  VARCHAR(300),
    CONSTRAINT fk_mo_fee_change_mo FOREIGN KEY (mo_id) REFERENCES mfg_order (id)
);
CREATE INDEX idx_mo_fee_change_status ON mo_fee_change (status);
