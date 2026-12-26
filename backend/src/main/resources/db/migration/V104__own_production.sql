-- 自有生产开关和批生产记录的完整性（V104）。语法同时兼容 MySQL 8 与 H2（MySQL 模式）。

-- 自有生产开关，只有一行。以前下过自产工单、维护过工艺路线的保持打开，其他的默认关闭。
CREATE TABLE own_production_setting (
    id BIGINT PRIMARY KEY,
    enabled BOOLEAN NOT NULL,
    reason VARCHAR(300),
    changed_by VARCHAR(64),
    changed_at DATETIME
);
INSERT INTO own_production_setting (id, enabled)
SELECT 1, CASE WHEN EXISTS (SELECT 1 FROM mfg_order WHERE mo_type = 'OWN') OR EXISTS (SELECT 1 FROM routing_step) THEN TRUE ELSE FALSE END;

-- 工艺路线分版本，质量安全负责人签批后生效。原来只有一份的 routing_step 转成第 1 版，之后不再使用。
CREATE TABLE routing_version (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    fg_item_id BIGINT NOT NULL,
    version_no INT NOT NULL,
    status VARCHAR(12) NOT NULL,              -- PENDING / EFFECTIVE / SUPERSEDED / REJECTED / WITHDRAWN
    change_note VARCHAR(300) NOT NULL,
    submitted_by VARCHAR(64) NOT NULL,
    submitted_at DATETIME NOT NULL,
    decided_by VARCHAR(64),
    decided_at DATETIME,
    decide_note VARCHAR(300),
    CONSTRAINT uk_routing_version UNIQUE (fg_item_id, version_no),
    CONSTRAINT fk_routing_version_item FOREIGN KEY (fg_item_id) REFERENCES item (id)
);
CREATE TABLE routing_version_step (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    version_id BIGINT NOT NULL,
    step_no INT NOT NULL,
    name VARCHAR(100) NOT NULL,
    instruction VARCHAR(500),
    critical BOOLEAN NOT NULL,
    ipc_name VARCHAR(60),
    ipc_min DECIMAL(18, 4),
    ipc_max DECIMAL(18, 4),
    ipc_unit VARCHAR(20),
    requires_equipment BOOLEAN NOT NULL,
    bulk_step BOOLEAN NOT NULL,
    CONSTRAINT uk_routing_version_step UNIQUE (version_id, step_no),
    CONSTRAINT fk_routing_version_step FOREIGN KEY (version_id) REFERENCES routing_version (id)
);
INSERT INTO routing_version (fg_item_id, version_no, status, change_note, submitted_by, submitted_at)
SELECT DISTINCT fg_item_id, 1, 'EFFECTIVE', '升级前已在使用的工艺路线，没有签批记录', 'system', CURRENT_TIMESTAMP FROM routing_step;
INSERT INTO routing_version_step (version_id, step_no, name, instruction, critical, ipc_name, ipc_min, ipc_max, ipc_unit, requires_equipment, bulk_step)
SELECT v.id, s.step_no, s.name, s.instruction, s.critical, s.ipc_name, s.ipc_min, s.ipc_max, s.ipc_unit, s.requires_equipment, s.bulk_step
FROM routing_step s JOIN routing_version v ON v.fg_item_id = s.fg_item_id;
DROP TABLE routing_step;

-- 生产区域：清场时从这里选，同一区域同一时间只能有一张单在做。以前手填过的名称转成区域。
CREATE TABLE work_area (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    note VARCHAR(300),
    active BOOLEAN NOT NULL,
    created_by VARCHAR(64) NOT NULL,
    created_at DATETIME NOT NULL,
    CONSTRAINT uk_work_area UNIQUE (name)
);
INSERT INTO work_area (name, active, created_by, created_at)
SELECT DISTINCT area, TRUE, 'system', CURRENT_TIMESTAMP FROM line_clearance;

-- 清场：记区域；完工后清场可以由质量部门作废重做，作废的保留。
ALTER TABLE line_clearance ADD COLUMN area_id BIGINT;
ALTER TABLE line_clearance ADD COLUMN dup_key VARCHAR(40);
ALTER TABLE line_clearance ADD COLUMN voided_by VARCHAR(64);
ALTER TABLE line_clearance ADD COLUMN voided_at DATETIME;
ALTER TABLE line_clearance ADD COLUMN void_reason VARCHAR(300);
UPDATE line_clearance SET area_id = (SELECT a.id FROM work_area a WHERE a.name = line_clearance.area), dup_key = CONCAT(mo_id, '/', phase);
-- 外键 fk_clearance_mo 在 MySQL 上借用了原来的唯一索引，先建普通索引再删
CREATE INDEX idx_clearance_mo ON line_clearance (mo_id);
ALTER TABLE line_clearance DROP CONSTRAINT uk_clearance;
ALTER TABLE line_clearance ADD CONSTRAINT uk_clearance_dup UNIQUE (dup_key);
ALTER TABLE line_clearance ADD CONSTRAINT fk_clearance_area FOREIGN KEY (area_id) REFERENCES work_area (id);

-- 设备停用的原因分两种：校准不合格的，合格校准后恢复；人工停用的，只能由质量部门启用。
ALTER TABLE equipment ADD COLUMN stop_kind VARCHAR(12);
UPDATE equipment SET stop_kind = CASE WHEN stop_reason LIKE '校准不合格%' THEN 'CALIBRATION' ELSE 'MANUAL' END WHERE status = 'STOPPED';
-- 校准不合格要评估的使用范围：从哪天起用过它的工单（为空是从来没有合格记录，全部要评估）。
ALTER TABLE calibration_record ADD COLUMN affected_from DATE;
ALTER TABLE calibration_record ADD COLUMN affected_to DATE;

-- 发料时用的是哪一版工艺路线；物料平衡说明。
ALTER TABLE mfg_order ADD COLUMN routing_version_id BIGINT;
ALTER TABLE mfg_order ADD COLUMN balance_note VARCHAR(300);
ALTER TABLE mfg_order ADD CONSTRAINT fk_mo_routing_version FOREIGN KEY (routing_version_id) REFERENCES routing_version (id);

-- 自产余料退库：先申请，质量部门确认后才回到可用库存。
CREATE TABLE material_return (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    mo_id BIGINT NOT NULL,
    batch_id BIGINT NOT NULL,
    warehouse_id BIGINT NOT NULL,
    item_id BIGINT NOT NULL,
    qty DECIMAL(18, 4) NOT NULL,
    reason VARCHAR(300) NOT NULL,
    status VARCHAR(10) NOT NULL,              -- PENDING / ACCEPTED / REJECTED / CLOSED
    requested_by VARCHAR(64) NOT NULL,
    requested_at DATETIME NOT NULL,
    decided_by VARCHAR(64),
    decided_at DATETIME,
    decide_note VARCHAR(300),
    CONSTRAINT fk_material_return_mo FOREIGN KEY (mo_id) REFERENCES mfg_order (id),
    CONSTRAINT fk_material_return_batch FOREIGN KEY (batch_id) REFERENCES batch (id)
);

-- 自产批次在系统里没有批记录的，放行时写明纸质记录在哪里。
ALTER TABLE quality_decision ADD COLUMN batch_record_note VARCHAR(300);
