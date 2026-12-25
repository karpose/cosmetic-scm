-- 受托厂手里的物料：到货签收、定期对账、余料退回和销毁，留厂余料给下一张委托单用
-- （《化妆品生产质量管理规范》第四十三、四十四、五十三、五十四条；检查要点委托生产版第 10、12 项）。
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。

-- 从品牌方自有仓发往受托厂的发料、补料要签收；用留厂余料发的不用。升级以前的发料不要求补签
ALTER TABLE mfg_issue ADD COLUMN need_receipt BOOLEAN DEFAULT FALSE NOT NULL;

-- 1. 到货签收：一条发料明细签一次，只增不改；有差异的由质量部门处理。
--    取消委托单会删掉发料明细，签收记录要留下，所以 issue_id 不建外键，数量存快照
CREATE TABLE oem_material_receipt (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    issue_id      BIGINT         NOT NULL,
    mo_id         BIGINT         NOT NULL,
    factory_id    BIGINT         NOT NULL,
    batch_id      BIGINT         NOT NULL,
    item_id       BIGINT         NOT NULL,
    sent_qty      DECIMAL(18, 4) NOT NULL,
    received_qty  DECIMAL(18, 4) NOT NULL,
    received_on   DATE           NOT NULL,
    -- 数量不符，或者数量相符但有破损、批号不符等问题；problem_note 写具体情况
    has_problem   BOOLEAN        NOT NULL,
    problem_note  VARCHAR(300),
    -- PORTAL 门户签收、OFFLINE 线下签收由品牌方登记
    method        VARCHAR(10)    NOT NULL,
    receiver      VARCHAR(64)    NOT NULL,
    created_by    VARCHAR(64)    NOT NULL,
    created_at    DATETIME       NOT NULL,
    -- 差异的处理：LOSS 登记损耗、EXPLAINED 核实说明
    resolution    VARCHAR(10),
    resolve_note  VARCHAR(300),
    resolved_by   VARCHAR(64),
    resolved_at   DATETIME,
    CONSTRAINT uk_oem_receipt_issue UNIQUE (issue_id),
    CONSTRAINT fk_oem_receipt_mo FOREIGN KEY (mo_id) REFERENCES mfg_order (id),
    CONSTRAINT fk_oem_receipt_factory FOREIGN KEY (factory_id) REFERENCES partner (id),
    CONSTRAINT fk_oem_receipt_batch FOREIGN KEY (batch_id) REFERENCES batch (id),
    CONSTRAINT fk_oem_receipt_item FOREIGN KEY (item_id) REFERENCES item (id)
);

-- 2. 寄存物料对账：受托厂按批报实盘数量，和寄存仓账面比；有差异的由质量部门逐批处理
CREATE TABLE oem_material_count (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    count_no      VARCHAR(40)    NOT NULL,
    factory_id    BIGINT         NOT NULL,
    warehouse_id  BIGINT         NOT NULL,
    counted_on    DATE           NOT NULL,
    method        VARCHAR(10)    NOT NULL,
    counter       VARCHAR(64)    NOT NULL,
    -- 实物有、账上没有的料
    extra_note    VARCHAR(300),
    batch_count   INT            NOT NULL,
    diff_count    INT            NOT NULL,
    -- MATCHED 相符、PENDING 差异待处理、RESOLVED 差异已处理
    status        VARCHAR(10)    NOT NULL,
    resolve_note  VARCHAR(300),
    resolved_by   VARCHAR(64),
    resolved_at   DATETIME,
    -- 按实盘调整寄存仓账面的盘点单
    inv_doc_no    VARCHAR(40),
    created_by    VARCHAR(64)    NOT NULL,
    created_at    DATETIME       NOT NULL,
    CONSTRAINT uk_oem_count_no UNIQUE (count_no),
    CONSTRAINT fk_oem_count_factory FOREIGN KEY (factory_id) REFERENCES partner (id),
    CONSTRAINT fk_oem_count_warehouse FOREIGN KEY (warehouse_id) REFERENCES warehouse (id)
);
CREATE TABLE oem_material_count_line (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    count_id      BIGINT         NOT NULL,
    batch_id      BIGINT         NOT NULL,
    item_id       BIGINT         NOT NULL,
    book_qty      DECIMAL(18, 4) NOT NULL,
    counted_qty   DECIMAL(18, 4) NOT NULL,
    note          VARCHAR(300),
    -- ADJUST 按差异调整账面、EXPLAINED 已在委托单登记损耗或核实说明
    resolution    VARCHAR(10),
    resolve_note  VARCHAR(300),
    CONSTRAINT uk_oem_count_line UNIQUE (count_id, batch_id),
    CONSTRAINT fk_oem_count_line_count FOREIGN KEY (count_id) REFERENCES oem_material_count (id),
    CONSTRAINT fk_oem_count_line_batch FOREIGN KEY (batch_id) REFERENCES batch (id),
    CONSTRAINT fk_oem_count_line_item FOREIGN KEY (item_id) REFERENCES item (id)
);

-- 3. 余料处理：RETURN 退回自有仓（调拨单）、DESTROY 在受托厂销毁（报废单，质量部门签批）。明细在对应的库存作业单里
CREATE TABLE oem_material_disposal (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    disposal_no     VARCHAR(40)  NOT NULL,
    kind            VARCHAR(10)  NOT NULL,
    factory_id      BIGINT       NOT NULL,
    warehouse_id    BIGINT       NOT NULL,
    inv_doc_id      BIGINT       NOT NULL,
    handled_on      DATE         NOT NULL,
    reason          VARCHAR(300) NOT NULL,
    -- 销毁方式和见证人，退回的为空
    method_note     VARCHAR(300),
    witness         VARCHAR(100),
    signed_by_name  VARCHAR(64),
    created_by      VARCHAR(64)  NOT NULL,
    created_at      DATETIME     NOT NULL,
    CONSTRAINT uk_oem_disposal_no UNIQUE (disposal_no),
    CONSTRAINT fk_oem_disposal_factory FOREIGN KEY (factory_id) REFERENCES partner (id),
    CONSTRAINT fk_oem_disposal_warehouse FOREIGN KEY (warehouse_id) REFERENCES warehouse (id),
    CONSTRAINT fk_oem_disposal_doc FOREIGN KEY (inv_doc_id) REFERENCES inv_doc (id)
);

-- 4. 受托厂完工申报时填的品牌供料余料，留在寄存仓
CREATE TABLE oem_report_leftover (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    report_id  BIGINT         NOT NULL,
    batch_id   BIGINT         NOT NULL,
    qty        DECIMAL(18, 4) NOT NULL,
    CONSTRAINT uk_oem_report_leftover UNIQUE (report_id, batch_id),
    CONSTRAINT fk_oem_leftover_report FOREIGN KEY (report_id) REFERENCES oem_report (id),
    CONSTRAINT fk_oem_leftover_batch FOREIGN KEY (batch_id) REFERENCES batch (id)
);
