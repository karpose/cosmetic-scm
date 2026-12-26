-- 采购申请（V105）：生产、仓库、质量等部门提出要买什么料，采购批准后转成采购单，跟踪到到货。
-- 语法同时兼容 MySQL 8 与 H2（MySQL 模式）。
CREATE TABLE purchase_request (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_no VARCHAR(40) NOT NULL,
    -- 为哪张生产单或委托单备料，选填
    mo_id BIGINT,
    needed_by DATE NOT NULL,
    reason VARCHAR(300) NOT NULL,
    -- PENDING 待批准、APPROVED 已批准（下单和到货进度按关联的采购单算）、RETURNED 已退回、DONE 已到齐、CLOSED 已关闭、CANCELLED 已撤回
    status VARCHAR(12) NOT NULL,
    requested_by VARCHAR(64) NOT NULL,
    requested_at DATETIME NOT NULL,
    -- 最近一次批准或退回
    decided_by VARCHAR(64),
    decided_at DATETIME,
    decision_note VARCHAR(300),
    -- 撤回或关闭
    closed_by VARCHAR(64),
    closed_at DATETIME,
    close_reason VARCHAR(300),
    done_at DATETIME,
    CONSTRAINT uk_purchase_request_no UNIQUE (request_no),
    CONSTRAINT fk_purchase_request_mo FOREIGN KEY (mo_id) REFERENCES mfg_order (id)
);
CREATE INDEX idx_purchase_request_status ON purchase_request (status);

CREATE TABLE purchase_request_line (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_id BIGINT NOT NULL,
    line_no INT NOT NULL,
    item_id BIGINT NOT NULL,
    qty DECIMAL(18, 4) NOT NULL,
    note VARCHAR(200),
    CONSTRAINT fk_purchase_request_line_request FOREIGN KEY (request_id) REFERENCES purchase_request (id),
    CONSTRAINT fk_purchase_request_line_item FOREIGN KEY (item_id) REFERENCES item (id)
);

-- 申请的哪一行由哪张采购单的哪一行满足，满足多少。一行申请可以分几张单下，几个申请也可以合成一行采购。
CREATE TABLE purchase_request_order (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_line_id BIGINT NOT NULL,
    po_id BIGINT NOT NULL,
    po_line_id BIGINT NOT NULL,
    qty DECIMAL(18, 4) NOT NULL,
    created_by VARCHAR(64) NOT NULL,
    created_at DATETIME NOT NULL,
    CONSTRAINT fk_purchase_request_order_line FOREIGN KEY (request_line_id) REFERENCES purchase_request_line (id),
    CONSTRAINT fk_purchase_request_order_po FOREIGN KEY (po_id) REFERENCES purchase_order (id),
    CONSTRAINT fk_purchase_request_order_po_line FOREIGN KEY (po_line_id) REFERENCES po_line (id)
);
