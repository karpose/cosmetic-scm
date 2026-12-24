-- 同一产品的几个规格（只有净含量、包装不同）：其他规格挂到主规格下，注册备案、合规资料、配方的原料部分都以主规格为准。
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。

-- 主规格；自己就是主规格、或者只有一个规格的为空
ALTER TABLE item ADD COLUMN main_item_id BIGINT;
ALTER TABLE item ADD CONSTRAINT fk_item_main FOREIGN KEY (main_item_id) REFERENCES item (id);

-- 其他规格的配方版本对应主规格的哪一版：安全评估、检验报告按主规格那一版登记
ALTER TABLE formula_version ADD COLUMN main_version_id BIGINT;
ALTER TABLE formula_version ADD CONSTRAINT fk_formula_version_main FOREIGN KEY (main_version_id) REFERENCES formula_version (id);
