package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.PoApproval;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 生产单：自产工单与委托生产单共用。 */
@Entity
@Table(name = "mfg_order")
@Getter
@Setter
@NoArgsConstructor
public class MfgOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String moNo;

    @Enumerated(EnumType.STRING)
    private MoType moType;

    private Long factoryId;

    /** 做出来的是什么：成品，配制料体的单子是半成品。 */
    private Long fgItemId;

    /** 做哪一段工序；分段委托的配制和灌装各是一张单。 */
    @Enumerated(EnumType.STRING)
    private com.cosmetic.scm.domain.MoStage stage = com.cosmetic.scm.domain.MoStage.WHOLE;

    /** 注册备案、一致性审核、委托合同看哪个成品：配制料体的单子是它所属的成品，其他单子就是 fgItemId。 */
    private Long productId;

    /** 分段生产的半成品：配制单产出它，灌装单领用它；全部工序一起做的为空。 */
    private Long bulkItemId;

    /** 灌装单发料时记下的成品有效期起算规则；没发料的、不是灌装的、返工的为空。 */
    @Enumerated(EnumType.STRING)
    private com.cosmetic.scm.domain.ShelfFrom shelfFrom;

    private BigDecimal plannedQty;

    private LocalDate plannedDate;

    @Enumerated(EnumType.STRING)
    private MoStatus status;

    /** 最近一次完工的成品批次。分批完工的有几个，全部的看 {@link MoOutput}。 */
    private Long outBatchId;

    /** 各批合计的实际产量；分批完工、还没结束的是到现在为止的合计。 */
    private BigDecimal actualQty;

    private BigDecimal receivedQty;

    private String receivedNote;

    public BigDecimal getReceivedQty() {
        return receivedQty == null ? actualQty : receivedQty;
    }

    private String createdBy;

    private LocalDateTime createdAt;

    private LocalDateTime issuedAt;

    private LocalDateTime completedAt;

    /** 这张单用的配方版本：未发料时跟随最新生效版本，发料后锁定。 */
    private Long formulaVersionId;

    private String cancelReason;

    private String cancelledBy;

    private LocalDateTime cancelledAt;

    /** 委外加工含税单位加工费（仅委托生产单用于对账）。 */
    private BigDecimal processingUnitFee;

    /** 加工费的基准：第一次录入的加工费，之后改到超过它要另一个人签批。 */
    private BigDecimal processingBaseFee;

    /** 委外加工费税率（%）。 */
    private BigDecimal processingTaxRate;

    /** 委外发料转入的受托厂寄存仓 ID（仅受托厂配置了寄存仓时非空，完工核销或取消时从此仓扣减）。 */
    private Long oemWarehouseId;

    /** 整批报废的原因、签批人和时间。 */
    private String scrapReason;

    private String scrappedBy;

    private LocalDateTime scrappedAt;

    /** 生产日期早于发料日期时的说明。 */
    private String mfgDateNote;

    /** 完工时写的物料平衡说明，分批完工的是最近一批的。 */
    private String balanceNote;

    /** 自产工单发料时用的是哪一版工艺路线。 */
    private Long routingVersionId;

    /** 委托单的审批，和生产状态分开。待审批的不能发料、打印，受托厂也看不到。 */
    @Enumerated(EnumType.STRING)
    private PoApproval approvalStatus = PoApproval.NONE;

    private String approvalReason;

    private String approvedBy;

    private LocalDateTime approvedAt;

    private String approvalNote;

    /** 待审批期间最后改过这张单的人，不能审批。 */
    private String editedBy;

    /** 第几版：审批后每次变更加 1，受托厂要重新确认。 */
    private int revisionNo = 1;

    private LocalDateTime revisedAt;

    /** 分批完工后不再生产、提前结束时的说明。 */
    private String finishNote;

    /** 受托厂第一次承诺的交期，写入后不再改；之后改过的看 promisedDate。 */
    private LocalDate firstPromisedDate;

    private LocalDate promisedDate;

    /** 返工单：被返工的不合格成品批次。正常生产的为空。 */
    private Long reworkOfBatchId;

    /** 返工单的不合格原因分析、能不能返工的评估、返工方案、返工控制文件编号（GMP 第四十四条）。 */
    private String reworkReason;

    private String reworkAssessment;

    private String reworkPlan;

    private String reworkDocNo;

    /** APS 计划开工日期（选填；未填时按 plannedDate 推算）。 */
    private LocalDate plannedStartDate;

    /** APS 排产生产区域（自有工厂排产产线/车间）。 */
    private Long workAreaId;

    /** APS 排程优先级（1-100，数值越小越优先，默认 50）。 */
    private int priority = 50;

    /** APS 排程冻结锁（锁定后自动重排不移动该工单）。 */
    private boolean scheduleLocked = false;

    @PrePersist
    void fillProduct() {
        if (productId == null) {
            productId = fgItemId;
        }
    }

    /** 只配制料体，产出是半成品。 */
    public boolean bulk() {
        return stage == com.cosmetic.scm.domain.MoStage.BULK;
    }

    /** 只灌装和包装，料体是另一张单做的。 */
    public boolean filling() {
        return stage == com.cosmetic.scm.domain.MoStage.FILLING;
    }

    public boolean rework() {
        return reworkOfBatchId != null;
    }

    /** 受托厂能看到的：不用审批的和已经批准的。 */
    public boolean visibleToFactory() {
        return approvalStatus == PoApproval.NONE || approvalStatus == PoApproval.APPROVED;
    }

    /** 分批完工、还有后续批次的：已经入过库，单子还没有结束。 */
    public boolean partlyDone() {
        return status == MoStatus.ISSUED && actualQty != null;
    }

    /** 还没做出来的计划数量；做多了的算 0。 */
    public BigDecimal remainingQty() {
        return actualQty == null ? plannedQty : plannedQty.subtract(actualQty).max(BigDecimal.ZERO);
    }

    /** 受托厂什么时候能看到现在这一版。 */
    public LocalDateTime sentAt() {
        return revisedAt != null ? revisedAt : approvedAt != null ? approvedAt : createdAt;
    }

    void revise(LocalDateTime at) {
        revisionNo++;
        revisedAt = at;
    }
}
