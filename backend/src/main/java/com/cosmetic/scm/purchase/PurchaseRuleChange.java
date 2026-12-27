package com.cosmetic.scm.purchase;

import java.time.LocalDateTime;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 采购规则的一次修改，只增不改。 */
@Entity
@Table(name = "purchase_rule_change")
@Getter
@Setter
@NoArgsConstructor
public class PurchaseRuleChange {

    /** 有条件合格能否下单。 */
    public static final String CONDITIONAL = "CONDITIONAL";
    /** 采购改价免签额度，含金额。 */
    public static final String RAISE_FREE = "RAISE_FREE";
    /** 没列入名录的来源能不能下单和放行。 */
    public static final String LISTED_SOURCE = "LISTED_SOURCE";

    /** 采购单审批线，含金额。 */
    public static final String PO_APPROVAL = "PO_APPROVAL";

    /** 没有来料验收记录的能不能检验放行。 */
    public static final String RECEIPT_CHECK = "RECEIPT_CHECK";

    /** 允许超收的比例。 */
    public static final String OVER_RECEIPT = "OVER_RECEIPT";
    public static final String CONTRACT = "CONTRACT";

    /** 关键原料没有留样的能不能检验放行。 */
    public static final String RAW_SAMPLE = "RAW_SAMPLE";

    /** 委托单的审批线。 */
    public static final String OEM_APPROVAL = "OEM_APPROVAL";

    /** 分段委托的成品有效期从哪天算。 */
    public static final String SHELF_FROM = "SHELF_FROM";

    /** 起订量与订货倍数是否强制校验。 */
    public static final String SUPPLY_TERM = "SUPPLY_TERM";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String ruleCode;
    private String beforeText;
    private String afterText;
    private String reason;
    private String changedBy;
    private LocalDateTime changedAt;
}
