-- V115: APS / MRP 计划模块完整性增强
-- 1. BOM 与配方版本行支持损耗率（scrap_pct）
-- 2. 物料主数据支持原包材安全库存（safety_stock）与标准检验周期（qc_lead_days）
-- 3. 生产区域与受托厂支持日标准产能（daily_capacity）与换产清场耗时（changeover_hours）
-- 4. 生产单支持 APS 排程字段：计划开工日、排产区域、优先级、排程冻结锁
-- 5. S&OP 人工需求预测修正表（demand_forecast_override）
-- 6. 计划快照与达成率追踪表（plan_snapshot / plan_snapshot_line）

ALTER TABLE bom_line ADD COLUMN scrap_pct DECIMAL(6,2) NOT NULL DEFAULT 0.00;
ALTER TABLE formula_line ADD COLUMN scrap_pct DECIMAL(6,2) NOT NULL DEFAULT 0.00;

ALTER TABLE item ADD COLUMN safety_stock DECIMAL(14,4) NOT NULL DEFAULT 0;
ALTER TABLE item ADD COLUMN qc_lead_days INT NOT NULL DEFAULT 0;

ALTER TABLE work_area ADD COLUMN daily_capacity DECIMAL(14,2);
ALTER TABLE work_area ADD COLUMN changeover_hours DECIMAL(6,2) NOT NULL DEFAULT 0;

ALTER TABLE partner ADD COLUMN daily_capacity DECIMAL(14,2);

ALTER TABLE mfg_order ADD COLUMN planned_start_date DATE;
ALTER TABLE mfg_order ADD COLUMN work_area_id BIGINT;
ALTER TABLE mfg_order ADD COLUMN priority INT NOT NULL DEFAULT 50;
ALTER TABLE mfg_order ADD COLUMN schedule_locked BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE mfg_order ADD CONSTRAINT fk_mo_work_area FOREIGN KEY (work_area_id) REFERENCES work_area(id);
CREATE INDEX idx_mo_schedule ON mfg_order (work_area_id, planned_start_date, planned_date);

CREATE TABLE demand_forecast_override (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    item_id BIGINT NOT NULL,
    plan_month VARCHAR(7) NOT NULL,
    forecast_qty DECIMAL(14,4) NOT NULL,
    reason VARCHAR(300),
    updated_by VARCHAR(64) NOT NULL,
    updated_at DATETIME NOT NULL,
    CONSTRAINT uk_df_override UNIQUE (item_id, plan_month),
    CONSTRAINT fk_df_override_item FOREIGN KEY (item_id) REFERENCES item(id)
);

CREATE TABLE plan_snapshot (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    snapshot_no VARCHAR(40) NOT NULL UNIQUE,
    title VARCHAR(160) NOT NULL,
    params_json VARCHAR(500) NOT NULL,
    fg_count INT NOT NULL DEFAULT 0,
    below_rop_count INT NOT NULL DEFAULT 0,
    total_suggested DECIMAL(14,4) NOT NULL DEFAULT 0,
    note VARCHAR(500),
    created_by VARCHAR(64) NOT NULL,
    created_at DATETIME NOT NULL
);

CREATE TABLE plan_snapshot_line (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    snapshot_id BIGINT NOT NULL,
    item_id BIGINT NOT NULL,
    item_code VARCHAR(60) NOT NULL,
    item_name VARCHAR(160) NOT NULL,
    daily_demand DECIMAL(14,4) NOT NULL,
    available_qty DECIMAL(14,4) NOT NULL,
    wip_qty DECIMAL(14,4) NOT NULL,
    reorder_point DECIMAL(14,4) NOT NULL,
    suggested_qty DECIMAL(14,4) NOT NULL,
    planned_qty DECIMAL(14,4) NOT NULL DEFAULT 0,
    factory_id BIGINT,
    CONSTRAINT fk_psl_snapshot FOREIGN KEY (snapshot_id) REFERENCES plan_snapshot(id)
);
CREATE INDEX idx_psl_snapshot ON plan_snapshot_line (snapshot_id);
