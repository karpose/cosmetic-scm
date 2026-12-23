-- 标签审核清单（《化妆品标签管理办法》第五至七条、第十九条）逐项留结果；设计稿登记标签上标注的生产企业，
-- 成品上市放行时和这批的实际生产企业核对（第十条第三项，检查要点附 2 第 14 项）。

-- 标签上怎么标注生产企业：LISTED 标注了、NONE 这个包材不标注（标在别的包材上）；V71 以前的设计稿为空，由质量安全负责人补登。
ALTER TABLE label_artwork ADD COLUMN maker_mark VARCHAR(8);

-- 标签上印的生产企业。名称、地址、许可证编号是登记当时主数据的快照，之后主数据改了能看出标签没跟着改。
CREATE TABLE label_artwork_maker (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    artwork_id  BIGINT       NOT NULL,
    partner_id  BIGINT       NOT NULL,
    name        VARCHAR(100) NOT NULL,
    address     VARCHAR(200),
    license_no  VARCHAR(100),
    code_hint   VARCHAR(100),
    CONSTRAINT uk_label_artwork_maker UNIQUE (artwork_id, partner_id),
    CONSTRAINT fk_label_artwork_maker_artwork FOREIGN KEY (artwork_id) REFERENCES label_artwork (id),
    CONSTRAINT fk_label_artwork_maker_partner FOREIGN KEY (partner_id) REFERENCES partner (id)
);

CREATE TABLE label_artwork_check (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    artwork_id  BIGINT       NOT NULL,
    item        VARCHAR(20)  NOT NULL,
    result      VARCHAR(8)   NOT NULL,
    note        VARCHAR(300),
    CONSTRAINT uk_label_artwork_check UNIQUE (artwork_id, item),
    CONSTRAINT fk_label_artwork_check_artwork FOREIGN KEY (artwork_id) REFERENCES label_artwork (id)
);

-- 上市放行时标签标注生产企业的核对结果（LabelMakerRule.Status）和人工核对说明。期初批次和 V71 以前的放行为空。
ALTER TABLE quality_decision ADD COLUMN label_status VARCHAR(16);
ALTER TABLE quality_decision ADD COLUMN label_note VARCHAR(300);
