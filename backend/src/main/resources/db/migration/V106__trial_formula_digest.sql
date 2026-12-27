-- 历史试验不回填当前配方，避免把后改的内容当成原样品。
ALTER TABLE npd_trial ADD COLUMN formula_digest VARCHAR(64);
ALTER TABLE stability_study ADD COLUMN formula_digest VARCHAR(64);
