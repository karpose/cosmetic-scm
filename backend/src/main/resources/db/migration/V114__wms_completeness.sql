-- V114: WMS 仓储与运输模块完整性增强
-- 1. 仓库主数据支持启用/停用、地址、联系人；库存行支持关联贮存区域与货位编码
-- 2. 库存作业单支持盘点复核（SoD）、报废销毁方式/监销人/关联偏差
-- 3. 在库定期检查扩展支持原包材与半成品（scope）
-- 4. 贮存区域与运输记录支持关联监测设备（联动设备台账校准校验）
-- 5. 运输记录支持“在途 → 已签收”两阶段流转与仓间调拨运输（TRANSFER）
-- 6. 扫码核对独立持久化表（scan_check_log）

ALTER TABLE warehouse ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE warehouse ADD COLUMN address VARCHAR(200);
ALTER TABLE warehouse ADD COLUMN contact VARCHAR(100);

ALTER TABLE stock ADD COLUMN storage_area_id BIGINT;
ALTER TABLE stock ADD COLUMN bin_code VARCHAR(40);
ALTER TABLE stock ADD CONSTRAINT fk_stock_storage_area FOREIGN KEY (storage_area_id) REFERENCES storage_area(id);
CREATE INDEX idx_stock_area ON stock (storage_area_id);

ALTER TABLE inv_doc ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'COMPLETED';
ALTER TABLE inv_doc ADD COLUMN approved_by VARCHAR(64);
ALTER TABLE inv_doc ADD COLUMN approved_at DATETIME;
ALTER TABLE inv_doc ADD COLUMN approve_note VARCHAR(300);
ALTER TABLE inv_doc ADD COLUMN disposal_method VARCHAR(100);
ALTER TABLE inv_doc ADD COLUMN witness_name VARCHAR(64);
ALTER TABLE inv_doc ADD COLUMN deviation_id BIGINT;
ALTER TABLE inv_doc ADD CONSTRAINT fk_inv_doc_dev FOREIGN KEY (deviation_id) REFERENCES deviation(id);
CREATE INDEX idx_inv_doc_status ON inv_doc (status);

ALTER TABLE stock_check ADD COLUMN scope VARCHAR(20) NOT NULL DEFAULT 'FG';

ALTER TABLE storage_area ADD COLUMN equipment_id BIGINT;
ALTER TABLE storage_area ADD CONSTRAINT fk_storage_area_eq FOREIGN KEY (equipment_id) REFERENCES equipment(id);

ALTER TABLE transport_record MODIFY COLUMN direction VARCHAR(16) NOT NULL;
ALTER TABLE transport_record ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'DELIVERED';
ALTER TABLE transport_record ADD COLUMN equipment_id BIGINT;
ALTER TABLE transport_record ADD COLUMN delivered_by VARCHAR(64);
ALTER TABLE transport_record ADD CONSTRAINT fk_transport_record_eq FOREIGN KEY (equipment_id) REFERENCES equipment(id);
CREATE INDEX idx_transport_record_status ON transport_record (status);

ALTER TABLE transport_doc MODIFY COLUMN doc_type VARCHAR(12) NOT NULL;

CREATE TABLE scan_check_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    ref_type VARCHAR(10) NOT NULL,
    ref_no VARCHAR(40) NOT NULL,
    expected_text VARCHAR(2000) NOT NULL,
    scanned_text VARCHAR(2000) NOT NULL,
    missing_text VARCHAR(1000),
    unexpected_text VARCHAR(1000),
    passed BOOLEAN NOT NULL,
    operator VARCHAR(64) NOT NULL,
    checked_at DATETIME NOT NULL
);
CREATE INDEX idx_scan_check_ref ON scan_check_log (ref_type, ref_no, id);
