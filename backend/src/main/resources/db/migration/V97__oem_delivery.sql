-- 受托厂承诺的交期：记下第一次承诺和延期原因。语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
-- 第一次承诺写入后不再改，绩效里的承诺兑现按它算
ALTER TABLE mfg_order ADD COLUMN first_promised_date DATE;
ALTER TABLE mfg_order ADD COLUMN promised_date DATE;
-- 第一次承诺就晚于计划、或者比上次承诺晚的，要选原因；V97 以前的没有
ALTER TABLE oem_progress ADD COLUMN delay_cause VARCHAR(16);
-- 受托厂不用门户的由品牌方登记，写明受托厂的答复人
ALTER TABLE oem_progress ADD COLUMN offline BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE oem_progress ADD COLUMN factory_person VARCHAR(64);

UPDATE mfg_order SET first_promised_date = (SELECT p.promise_date FROM oem_progress p WHERE p.id =
    (SELECT MIN(q.id) FROM oem_progress q WHERE q.mo_id = mfg_order.id AND q.promise_date IS NOT NULL));
UPDATE mfg_order SET promised_date = (SELECT p.promise_date FROM oem_progress p WHERE p.id =
    (SELECT MAX(q.id) FROM oem_progress q WHERE q.mo_id = mfg_order.id AND q.promise_date IS NOT NULL));
