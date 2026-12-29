-- V112: OEM 协同委托生产模块完整性增强
-- 1) QMS 在线管控策略补齐 OEM_REQUIRE_REPORT_FILE 并与 OEM 拦截链路联动
-- 2) 受托生产监督发现项支持受托厂门户整改回复
-- 3) 受托厂门户标签设计稿版本确认台账（oem_artwork_ack）
-- 4) 产前首件确认（oem_first_article）与委外成品发运通知单 ASN（oem_shipment）
-- 5) 委托生产合同约定原料/包材损耗率上限、续签溯源、产品基准加工单价
-- 6) 受托厂门户发起寄存仓余料退回/就地销毁申请（oem_disposal_request）
-- 7) 受托生产年度监督计划（oem_supervision_plan）
-- 8) 受托厂绩效周期快照与门户改进通报（oem_perf_snapshot）
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。

INSERT INTO qms_policy (policy_code, enforced) VALUES ('OEM_REQUIRE_REPORT_FILE', TRUE);

ALTER TABLE oem_supervision_finding ADD COLUMN oem_reply VARCHAR(1000);
ALTER TABLE oem_supervision_finding ADD COLUMN oem_replied_by VARCHAR(64);
ALTER TABLE oem_supervision_finding ADD COLUMN oem_replied_at DATETIME;

CREATE TABLE oem_artwork_ack (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    artwork_id BIGINT       NOT NULL,
    factory_id BIGINT       NOT NULL,
    acked_by   VARCHAR(64)  NOT NULL,
    acked_at   DATETIME     NOT NULL,
    note       VARCHAR(300),
    CONSTRAINT uk_oem_artwork_ack UNIQUE (artwork_id, factory_id),
    CONSTRAINT fk_oaa_factory FOREIGN KEY (factory_id) REFERENCES partner (id)
);
CREATE INDEX idx_oaa_factory ON oem_artwork_ack (factory_id);

CREATE TABLE oem_first_article (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    check_no       VARCHAR(32)    NOT NULL,
    mo_id          BIGINT         NOT NULL,
    factory_id     BIGINT         NOT NULL,
    sample_qty     DECIMAL(18, 4) NOT NULL,
    packaging_ok   BOOLEAN        NOT NULL,
    coding_ok      BOOLEAN        NOT NULL,
    net_content_ok BOOLEAN        NOT NULL,
    sealing_ok     BOOLEAN        NOT NULL,
    appearance_ok  BOOLEAN        NOT NULL,
    note           VARCHAR(1000),
    status         VARCHAR(16)    NOT NULL,
    submitted_by   VARCHAR(64)    NOT NULL,
    submitted_at   DATETIME       NOT NULL,
    reviewed_by    VARCHAR(64),
    reviewed_at    DATETIME,
    review_note    VARCHAR(500),
    CONSTRAINT uk_oem_first_article_no UNIQUE (check_no),
    CONSTRAINT fk_ofa_mo FOREIGN KEY (mo_id) REFERENCES mfg_order (id),
    CONSTRAINT fk_ofa_factory FOREIGN KEY (factory_id) REFERENCES partner (id)
);
CREATE INDEX idx_ofa_mo ON oem_first_article (mo_id, status);

CREATE TABLE oem_shipment (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    ship_no          VARCHAR(32)    NOT NULL,
    mo_id            BIGINT         NOT NULL,
    factory_id       BIGINT         NOT NULL,
    ext_batch_no     VARCHAR(60),
    ship_qty         DECIMAL(18, 4) NOT NULL,
    carton_count     INT,
    pallet_count     INT,
    carrier          VARCHAR(100)   NOT NULL,
    tracking_no      VARCHAR(100)   NOT NULL,
    vehicle_no       VARCHAR(40),
    ship_date        DATE           NOT NULL,
    expected_arrival DATE,
    temp_condition   VARCHAR(100),
    note             VARCHAR(500),
    status           VARCHAR(16)    NOT NULL,
    shipped_by       VARCHAR(64)    NOT NULL,
    shipped_at       DATETIME       NOT NULL,
    received_by      VARCHAR(64),
    received_at      DATETIME,
    receive_note     VARCHAR(500),
    CONSTRAINT uk_oem_shipment_no UNIQUE (ship_no),
    CONSTRAINT fk_os_mo FOREIGN KEY (mo_id) REFERENCES mfg_order (id),
    CONSTRAINT fk_os_factory FOREIGN KEY (factory_id) REFERENCES partner (id)
);
CREATE INDEX idx_os_mo ON oem_shipment (mo_id, status);

ALTER TABLE oem_contract ADD COLUMN rm_loss_limit_pct DECIMAL(5, 2) NOT NULL DEFAULT 5.00;
ALTER TABLE oem_contract ADD COLUMN pk_loss_limit_pct DECIMAL(5, 2) NOT NULL DEFAULT 3.00;
ALTER TABLE oem_contract ADD COLUMN renewed_from_id BIGINT;

ALTER TABLE oem_contract_product ADD COLUMN base_unit_fee DECIMAL(18, 4);
ALTER TABLE oem_contract_product ADD COLUMN base_tax_rate DECIMAL(5, 2);

CREATE TABLE oem_disposal_request (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_no   VARCHAR(32)    NOT NULL,
    factory_id   BIGINT         NOT NULL,
    warehouse_id BIGINT         NOT NULL,
    kind         VARCHAR(16)    NOT NULL,
    batch_id     BIGINT         NOT NULL,
    qty          DECIMAL(18, 4) NOT NULL,
    reason       VARCHAR(500)   NOT NULL,
    method_note  VARCHAR(300),
    status       VARCHAR(16)    NOT NULL,
    requested_by VARCHAR(64)    NOT NULL,
    requested_at DATETIME       NOT NULL,
    reviewed_by  VARCHAR(64),
    reviewed_at  DATETIME,
    review_note  VARCHAR(500),
    CONSTRAINT uk_oem_disp_req_no UNIQUE (request_no),
    CONSTRAINT fk_odr_factory FOREIGN KEY (factory_id) REFERENCES partner (id),
    CONSTRAINT fk_odr_wh FOREIGN KEY (warehouse_id) REFERENCES warehouse (id),
    CONSTRAINT fk_odr_batch FOREIGN KEY (batch_id) REFERENCES batch (id)
);
CREATE INDEX idx_odr_factory ON oem_disposal_request (factory_id, status);

CREATE TABLE oem_supervision_plan (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    plan_year      INT          NOT NULL,
    factory_id     BIGINT       NOT NULL,
    planned_month  INT          NOT NULL,
    method         VARCHAR(24)  NOT NULL,
    risk_level     VARCHAR(16)  NOT NULL DEFAULT 'NORMAL',
    status         VARCHAR(16)  NOT NULL,
    supervision_id BIGINT,
    note           VARCHAR(500),
    created_by     VARCHAR(64)  NOT NULL,
    created_at     DATETIME     NOT NULL,
    CONSTRAINT fk_osp_factory FOREIGN KEY (factory_id) REFERENCES partner (id),
    CONSTRAINT fk_osp_sup FOREIGN KEY (supervision_id) REFERENCES oem_supervision (id)
);
CREATE INDEX idx_osp_year ON oem_supervision_plan (plan_year, status);

CREATE TABLE oem_perf_snapshot (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    period_label     VARCHAR(32)  NOT NULL,
    period_from      DATE         NOT NULL,
    period_to        DATE         NOT NULL,
    factory_id       BIGINT       NOT NULL,
    pass_rate_pct    DECIMAL(5, 1),
    on_time_rate_pct DECIMAL(5, 1),
    overuse_rate_pct DECIMAL(5, 1),
    score            INT,
    grade            VARCHAR(8),
    published_to_oem BOOLEAN      NOT NULL DEFAULT FALSE,
    improvement_note VARCHAR(1000),
    published_by     VARCHAR(64),
    published_at     DATETIME,
    oem_ack_note     VARCHAR(500),
    oem_acked_by     VARCHAR(64),
    oem_acked_at     DATETIME,
    created_by       VARCHAR(64)  NOT NULL,
    created_at       DATETIME     NOT NULL,
    CONSTRAINT fk_ops_factory FOREIGN KEY (factory_id) REFERENCES partner (id)
);
CREATE INDEX idx_ops_factory ON oem_perf_snapshot (factory_id, published_to_oem);
