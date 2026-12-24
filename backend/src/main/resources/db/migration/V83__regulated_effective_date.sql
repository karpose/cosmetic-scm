-- 法规目录按施行日期分版本：同一物质可以有一条现行的和几条待施行的，到施行日自动换成新的一条。
-- effective_from 为空表示已施行、没登记日期。语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
ALTER TABLE regulated_substance ADD COLUMN effective_from DATE;
ALTER TABLE regulated_substance ADD COLUMN version_no INT NOT NULL DEFAULT 1;
ALTER TABLE regulated_substance ADD CONSTRAINT uk_regulated_inci_version UNIQUE (inci_key, version_no);
ALTER TABLE regulated_substance DROP CONSTRAINT uk_regulated_inci;
CREATE INDEX idx_regulated_effective ON regulated_substance (active, effective_from);

-- 同一物质的各版可以有相同的别名；别名不能属于两种物质由导入时校验
ALTER TABLE regulated_alias ADD CONSTRAINT uk_regulated_alias_substance UNIQUE (substance_id, alias_key);
ALTER TABLE regulated_alias DROP CONSTRAINT uk_regulated_alias;
CREATE INDEX idx_regulated_alias_key ON regulated_alias (alias_key);
