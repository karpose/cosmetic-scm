-- 出厂检验项目（检查要点附 2 第 13 项：检验项目至少包括出厂检验项目）。语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
-- 成品质量标准的检测项目：是不是出厂检验项目。已有的标准都没有标，由质量部门修订后标出，系统不代为判断
ALTER TABLE quality_spec_line ADD COLUMN factory_test BOOLEAN DEFAULT FALSE NOT NULL;

-- 上市放行时出厂检验项目的核对结果（FactoryTestRule.Status）。期初导入时直接放行的和 V73 以前的放行为空
ALTER TABLE quality_decision ADD COLUMN factory_test_status VARCHAR(16);
