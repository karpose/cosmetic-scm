-- 页面上能改的采购规则，只有一行。默认值和 V86 的固定规则一致
CREATE TABLE purchase_rule (
    id                     BIGINT         NOT NULL PRIMARY KEY,
    -- 审核结论“有条件合格”是否也列入合格名录
    conditional_qualifies  BOOLEAN        NOT NULL,
    -- 采购改价超过定标价或协议价时的免签额度：NONE 都要签批、AMOUNT 每张单累计多付的金额（元）、PCT 占基准金额的百分比
    raise_free_mode        VARCHAR(8)     NOT NULL,
    raise_free_value       DECIMAL(14, 2) NOT NULL
);
INSERT INTO purchase_rule (id, conditional_qualifies, raise_free_mode, raise_free_value) VALUES (1, FALSE, 'NONE', 0);

-- 每次修改留一条，只增不改
CREATE TABLE purchase_rule_change (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    -- CONDITIONAL 有条件合格能否下单、RAISE_FREE 改价免签额度
    rule_code    VARCHAR(16)  NOT NULL,
    before_text  VARCHAR(100) NOT NULL,
    after_text   VARCHAR(100) NOT NULL,
    reason       VARCHAR(300) NOT NULL,
    changed_by   VARCHAR(100) NOT NULL,
    changed_at   DATETIME     NOT NULL
);
