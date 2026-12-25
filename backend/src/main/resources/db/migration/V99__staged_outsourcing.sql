-- 分段委托和半成品：一家配制料体，另一家灌装和包装。语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
-- 半成品（item_type = SF）：属于哪个成品（主规格），使用期限按天算，由质量部定并写明依据（GMP 第四十四条第二款）
ALTER TABLE item ADD COLUMN bulk_of_item_id BIGINT;
ALTER TABLE item ADD COLUMN shelf_days INT;
ALTER TABLE item ADD COLUMN shelf_basis VARCHAR(200);
ALTER TABLE item ADD CONSTRAINT fk_item_bulk_of FOREIGN KEY (bulk_of_item_id) REFERENCES item (id);

-- 生产单做哪一段：WHOLE 全部工序、BULK 料体配制、FILLING 灌装和包装
ALTER TABLE mfg_order ADD COLUMN stage VARCHAR(12) NOT NULL DEFAULT 'WHOLE';
-- 注册备案、一致性审核、召回停产看的成品：配制料体的单子是它所属的成品，其他单子就是 fg_item_id
ALTER TABLE mfg_order ADD COLUMN product_id BIGINT;
UPDATE mfg_order SET product_id = fg_item_id;
ALTER TABLE mfg_order MODIFY COLUMN product_id BIGINT NOT NULL;
ALTER TABLE mfg_order ADD CONSTRAINT fk_mfg_order_product FOREIGN KEY (product_id) REFERENCES item (id);
-- 分段生产用的半成品：配制单产出它，灌装单领用它
ALTER TABLE mfg_order ADD COLUMN bulk_item_id BIGINT;
ALTER TABLE mfg_order ADD CONSTRAINT fk_mfg_order_bulk FOREIGN KEY (bulk_item_id) REFERENCES item (id);

-- 委托合同里每个成品委托哪些工序（检查要点委托生产版第 7 项：分段委托的要写明受托生产工序名称）
ALTER TABLE oem_contract_product ADD COLUMN stage VARCHAR(12) NOT NULL DEFAULT 'WHOLE';

-- 工艺路线哪些是配制工序：自有工厂只做其中一段时，批记录只带这一段的工序
ALTER TABLE routing_step ADD COLUMN bulk_step BOOLEAN NOT NULL DEFAULT FALSE;

-- 受托厂出厂半成品也要逐批留样（GMP 第十八条），料体按重量填，要能填小数
ALTER TABLE oem_report MODIFY COLUMN oem_retain_qty DECIMAL(18,4);

-- 用料体灌装的成品有效期从哪天算：BULK 料体配制日期、FILLING 灌装日期，质量安全负责人在采购规则页选
ALTER TABLE purchase_rule ADD COLUMN fg_shelf_from VARCHAR(12) NOT NULL DEFAULT 'BULK';
-- 灌装单首次发料时记下当时的规则，之后改规则不影响这张单，标签和系统才对得上
ALTER TABLE mfg_order ADD COLUMN shelf_from VARCHAR(12);
