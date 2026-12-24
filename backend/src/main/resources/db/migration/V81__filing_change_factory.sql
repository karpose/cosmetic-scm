-- 注册备案的变更事项、填报的生产企业和注销（《化妆品注册备案管理办法》第三十七条、第四十一至四十三条；
-- 《化妆品注册备案资料管理规定》第三十八至四十九条、第五十二条、第五十六条）。
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。

-- 登记完成的时间：同一天完成多条时，用它判断哪一条是现行的；V81 以前的为空
ALTER TABLE product_filing ADD COLUMN completed_at DATETIME;
ALTER TABLE product_filing ADD COLUMN cancelled_on DATE;
-- VOLUNTARY 不再生产、REFILE 要重新注册或备案、REVOKED 监管部门撤销或取消
ALTER TABLE product_filing ADD COLUMN cancel_kind VARCHAR(12);
ALTER TABLE product_filing ADD COLUMN cancel_reason VARCHAR(300);
ALTER TABLE product_filing ADD COLUMN cancelled_by VARCHAR(64);

-- 一次变更涉及的事项
CREATE TABLE filing_change (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    filing_id    BIGINT        NOT NULL,
    change_item  VARCHAR(12)   NOT NULL,
    -- 从什么改成什么
    detail       VARCHAR(500)  NOT NULL,
    CONSTRAINT uk_filing_change UNIQUE (filing_id, change_item),
    CONSTRAINT fk_filing_change_filing FOREIGN KEY (filing_id) REFERENCES product_filing (id)
);

-- 注册备案填报的生产企业。名称、地址、许可证编号是登记当时主数据的快照。没有记录表示还没登记
CREATE TABLE filing_factory (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    filing_id    BIGINT        NOT NULL,
    factory_id   BIGINT        NOT NULL,
    name         VARCHAR(100)  NOT NULL,
    address      VARCHAR(200),
    license_no   VARCHAR(100),
    CONSTRAINT uk_filing_factory UNIQUE (filing_id, factory_id),
    CONSTRAINT fk_filing_factory_filing FOREIGN KEY (filing_id) REFERENCES product_filing (id),
    CONSTRAINT fk_filing_factory_partner FOREIGN KEY (factory_id) REFERENCES partner (id)
);
CREATE INDEX idx_filing_factory_partner ON filing_factory (factory_id);
