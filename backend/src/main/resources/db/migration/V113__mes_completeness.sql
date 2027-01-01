-- V113: MES 生产执行模块完整性增强
-- 1. 清场三项核对持久化；生产区域关联环境监测区；工序记录开始时间
-- 2. 多参数及定性过程检验（IPC/CPP）；多设备关联
-- 3. 批记录受控更正（划改留痕 + QA/QSO 签批）；车间称量配料双人复核

ALTER TABLE line_clearance ADD COLUMN materials_cleared BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE line_clearance ADD COLUMN equipment_cleaned BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE line_clearance ADD COLUMN documents_cleared BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE work_area ADD COLUMN storage_area_id BIGINT;
ALTER TABLE work_area ADD CONSTRAINT fk_work_area_storage_area FOREIGN KEY (storage_area_id) REFERENCES storage_area(id);

ALTER TABLE batch_record_step ADD COLUMN started_at DATETIME;

CREATE TABLE routing_step_ipc (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    routing_step_id BIGINT NOT NULL,
    seq_no INT NOT NULL,
    name VARCHAR(80) NOT NULL,
    value_type VARCHAR(20) NOT NULL,
    ipc_min DECIMAL(18,4),
    ipc_max DECIMAL(18,4),
    ipc_unit VARCHAR(20),
    expected_text VARCHAR(200),
    CONSTRAINT fk_rsi_routing_step FOREIGN KEY (routing_step_id) REFERENCES routing_version_step(id)
);
CREATE INDEX idx_rsi_step ON routing_step_ipc (routing_step_id, seq_no);

CREATE TABLE batch_record_step_ipc (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    step_id BIGINT NOT NULL,
    seq_no INT NOT NULL,
    name VARCHAR(80) NOT NULL,
    value_type VARCHAR(20) NOT NULL,
    ipc_min DECIMAL(18,4),
    ipc_max DECIMAL(18,4),
    ipc_unit VARCHAR(20),
    expected_text VARCHAR(200),
    ipc_value DECIMAL(18,4),
    text_value VARCHAR(200),
    ipc_pass BOOLEAN,
    deviation_id BIGINT,
    CONSTRAINT fk_brsi_step FOREIGN KEY (step_id) REFERENCES batch_record_step(id),
    CONSTRAINT fk_brsi_dev FOREIGN KEY (deviation_id) REFERENCES deviation(id)
);
CREATE INDEX idx_brsi_step ON batch_record_step_ipc (step_id, seq_no);

CREATE TABLE batch_record_step_equipment (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    step_id BIGINT NOT NULL,
    equipment_id BIGINT NOT NULL,
    CONSTRAINT uq_brse_step_eq UNIQUE (step_id, equipment_id),
    CONSTRAINT fk_brse_step FOREIGN KEY (step_id) REFERENCES batch_record_step(id),
    CONSTRAINT fk_brse_eq FOREIGN KEY (equipment_id) REFERENCES equipment(id)
);
CREATE INDEX idx_brse_eq ON batch_record_step_equipment (equipment_id);

CREATE TABLE batch_record_step_correction (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    mo_id BIGINT NOT NULL,
    step_id BIGINT NOT NULL,
    step_no INT NOT NULL,
    field_name VARCHAR(60) NOT NULL,
    field_label VARCHAR(100) NOT NULL,
    old_value VARCHAR(500),
    new_value VARCHAR(500),
    new_ipc_value DECIMAL(18,4),
    new_ipc_pass BOOLEAN,
    ipc_item_id BIGINT,
    reason VARCHAR(300) NOT NULL,
    status VARCHAR(20) NOT NULL,
    requested_by VARCHAR(64) NOT NULL,
    requested_at DATETIME NOT NULL,
    decided_by VARCHAR(64),
    decided_at DATETIME,
    decide_note VARCHAR(300),
    CONSTRAINT fk_brsc_mo FOREIGN KEY (mo_id) REFERENCES mfg_order(id),
    CONSTRAINT fk_brsc_step FOREIGN KEY (step_id) REFERENCES batch_record_step(id)
);
CREATE INDEX idx_brsc_mo_status ON batch_record_step_correction (mo_id, status);
CREATE INDEX idx_brsc_step ON batch_record_step_correction (step_id);

CREATE TABLE batch_weighing_check (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    mo_id BIGINT NOT NULL,
    item_id BIGINT NOT NULL,
    batch_id BIGINT NOT NULL,
    theoretical_qty DECIMAL(18,4) NOT NULL,
    actual_qty DECIMAL(18,4) NOT NULL,
    unit VARCHAR(20) NOT NULL,
    weighed_by VARCHAR(64) NOT NULL,
    weighed_at DATETIME NOT NULL,
    verified_by VARCHAR(64),
    verified_at DATETIME,
    note VARCHAR(300),
    CONSTRAINT fk_bwc_mo FOREIGN KEY (mo_id) REFERENCES mfg_order(id),
    CONSTRAINT fk_bwc_item FOREIGN KEY (item_id) REFERENCES item(id),
    CONSTRAINT fk_bwc_batch FOREIGN KEY (batch_id) REFERENCES batch(id)
);
CREATE INDEX idx_bwc_mo ON batch_weighing_check (mo_id);
