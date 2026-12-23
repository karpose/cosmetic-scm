-- 受托生产企业的生产条件、生产能力变化的评估（《化妆品生产质量管理规范》第五十三条第二款；检查要点委托生产版第 10 项）。
-- 不再满足委托生产需要的停止委托：不能下新的委托单，也不能首次发料，质量安全负责人重新评估后才能恢复。
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
CREATE TABLE oem_change (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    change_no       VARCHAR(40)   NOT NULL,
    factory_id      BIGINT        NOT NULL,
    -- 变化的方面（OemChangeType，逗号隔开）
    change_types    VARCHAR(200)  NOT NULL,
    -- 怎么知道的（OemChangeSource）
    source          VARCHAR(20)   NOT NULL,
    found_on        DATE          NOT NULL,
    description     VARCHAR(1000) NOT NULL,
    -- PENDING 待评估、SATISFIED 仍满足、CONDITIONAL 整改后满足、STOPPED 停止委托、RESUMED 已恢复委托、CANCELLED 已撤回
    status          VARCHAR(12)   NOT NULL,
    created_by      VARCHAR(64)   NOT NULL,
    created_at      DATETIME      NOT NULL,
    opinion         VARCHAR(1000),
    -- 停止委托时：在做的委托单怎么处理、是否更换受托厂
    orders_plan     VARCHAR(1000),
    replacement     VARCHAR(500),
    capa_id         BIGINT,
    assessed_by     VARCHAR(64),
    assessed_at     DATETIME,
    resume_note     VARCHAR(1000),
    resumed_by      VARCHAR(64),
    resumed_at      DATETIME,
    cancel_reason   VARCHAR(300),
    cancelled_by    VARCHAR(64),
    cancelled_at    DATETIME,
    CONSTRAINT uk_oem_change_no UNIQUE (change_no),
    CONSTRAINT fk_oem_change_factory FOREIGN KEY (factory_id) REFERENCES partner (id),
    CONSTRAINT fk_oem_change_capa FOREIGN KEY (capa_id) REFERENCES capa (id)
);
CREATE INDEX idx_oem_change_factory ON oem_change (factory_id, status);
CREATE INDEX idx_oem_change_status ON oem_change (status);
