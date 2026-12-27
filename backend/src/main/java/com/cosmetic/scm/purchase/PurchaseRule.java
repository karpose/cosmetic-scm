package com.cosmetic.scm.purchase;

import java.math.BigDecimal;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.RaiseFreeMode;

/** 页面上能改的采购规则，整张表只有 id 为 1 的一行（迁移写入）。 */
@Entity
@Table(name = "purchase_rule")
@Getter
@Setter
@NoArgsConstructor
public class PurchaseRule {

    @Id
    private Long id;

    /** 审核结论“有条件合格”也列入合格名录。 */
    private boolean conditionalQualifies;

    @Enumerated(EnumType.STRING)
    private RaiseFreeMode raiseFreeMode;

    /** 元或百分比，看 raiseFreeMode；NONE 时是 0。 */
    private BigDecimal raiseFreeValue;

    /** 没有列入合格物料供应商名录的来源不能下单、不能检验放行；关着时只提醒。 */
    private boolean requireListedSource;

    /** 没有来料验收记录的不能检验放行；关着时只提醒。 */
    private boolean requireReceiptCheck;

    /** 关键原料没有留样的不能检验放行；关着时只提醒。 */
    private boolean requireRawSample;

    /** 没有有效采购合同的供应商不能下单；关着时只提醒。 */
    private boolean requireContract;

    /** 原料、包材每行累计最多比订购数量多收百分之几，0 是不能超收。 */
    private BigDecimal overReceiptRmPct;

    private BigDecimal overReceiptPkPct;

    /** 采购单含税金额达到这个数要另一个人审批，空的是不按金额审批。 */
    private BigDecimal approveFrom;

    /** 达到这个数要财务或管理员审批，空的是不分档。 */
    private BigDecimal seniorFrom;

    /** 委托单计划数量达到多少要另一个人审批，空的是不审批。 */
    private BigDecimal oemApproveQty;

    /** 用料体灌装的成品有效期从料体配制日期还是灌装日期算，之后发料的灌装单按它。 */
    @Enumerated(EnumType.STRING)
    private com.cosmetic.scm.domain.ShelfFrom fgShelfFrom;

    /** 下单和变更数量不合起订量或订货倍数时拦住；关着时只提醒。 */
    private boolean enforceSupplyTerm;

    public BigDecimal overReceiptPct(ItemType type) {
        return type == ItemType.PK ? overReceiptPkPct : overReceiptRmPct;
    }
}
