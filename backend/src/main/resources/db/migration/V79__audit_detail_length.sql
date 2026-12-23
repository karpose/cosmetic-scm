-- 审计内容放宽到 4000 字：管控参数的生效值快照接近 1000 字，后面的“和上次启动相比”会被截掉，查不到改了哪一项。
ALTER TABLE audit_log MODIFY COLUMN detail VARCHAR(4000);
