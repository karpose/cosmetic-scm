-- 旧单读取时入库数量按实际产量处理，历史放行不补扣库存。
ALTER TABLE mfg_order ADD COLUMN received_qty DECIMAL(18,4);
ALTER TABLE mfg_order ADD COLUMN received_note VARCHAR(300);
ALTER TABLE oem_report ADD COLUMN oem_retain_qty INT;
ALTER TABLE quality_decision ADD COLUMN retain_warehouse_id BIGINT;
