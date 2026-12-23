-- 委托方向受托方提供物料验收结果（《化妆品生产质量管理规范》第五十四条第二款；检查要点委托生产版第 12 项第 2 点）。
-- 品牌供料发给受托厂的每一批，验收结果（检验放行结论、报告编号、逐项结果）在代工厂门户可见，受托厂逐批确认收到；
-- 不用门户的由质量部门登记线下交接。放行后的检验结果不能再改，所以同一受托厂同一批只确认一次。
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
CREATE TABLE oem_result_ack (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    factory_id    BIGINT        NOT NULL,
    batch_id      BIGINT        NOT NULL,
    -- 冗余：物料
    item_id       BIGINT        NOT NULL,
    -- 确认时看到的检验放行报告编号
    report_no     VARCHAR(100),
    -- PORTAL 受托厂在门户确认、OFFLINE 质量部门登记线下交接
    method        VARCHAR(12)   NOT NULL,
    receiver      VARCHAR(64)   NOT NULL,
    note          VARCHAR(300),
    created_by    VARCHAR(64)   NOT NULL,
    created_at    DATETIME      NOT NULL,
    CONSTRAINT uk_oem_result_ack UNIQUE (factory_id, batch_id),
    CONSTRAINT fk_oem_result_ack_factory FOREIGN KEY (factory_id) REFERENCES partner (id),
    CONSTRAINT fk_oem_result_ack_batch FOREIGN KEY (batch_id) REFERENCES batch (id),
    CONSTRAINT fk_oem_result_ack_item FOREIGN KEY (item_id) REFERENCES item (id)
);
CREATE INDEX idx_oem_result_ack_created ON oem_result_ack (created_at);
