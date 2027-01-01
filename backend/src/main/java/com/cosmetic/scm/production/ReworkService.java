package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.Qty;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.domain.SupplierReturnStatus;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.domain.rules.ShelfLife;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.StockRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.master.WarehouseRepository;
import com.cosmetic.scm.production.OrderApprovalService.DecideReq;
import com.cosmetic.scm.production.ProductionService.MoView;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;
import com.cosmetic.scm.supplierreturn.SupplierReturn;
import com.cosmetic.scm.supplierreturn.SupplierReturnRepository;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 返工单（GMP 第四十四条）：判了不合格的成品，查清原因、评估能返工的，交原来的受托厂返工。
 * 要写原因分析、评估、返工方案和返工控制文件编号，质量部门批准后受托厂才看得到、才能发料，没有开关。
 * 返工后是新的成品批次，生产日期和有效期沿用原批次，要重新检验、重新上市放行。
 */
@Service
@RequiredArgsConstructor
public class ReworkService {

    static final String APPROVAL_REASON = "返工要质量部门批准";

    private final MfgOrderRepository orders;
    private final ProductionService production;
    private final OwnProductionRepository own;
    private final BatchRepository batches;
    private final StockRepository stocks;
    private final WarehouseRepository warehouses;
    private final SupplierReturnRepository returns;
    private final MasterLookup lookup;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record CreateReq(@NotNull(message = "请选择要返工的批次") Long batchId,
                            @NotNull(message = "请填写返工数量") @Positive(message = "返工数量要大于 0") @Qty BigDecimal qty,
                            LocalDate plannedDate,
                            @NotBlank(message = "请填写不合格的原因分析") @Size(max = 500) String reason,
                            @NotBlank(message = "请填写能不能返工的评估") @Size(max = 500) String assessment,
                            @NotBlank(message = "请填写返工方案") @Size(max = 1000) String plan,
                            @NotBlank(message = "请填写返工控制文件编号") @Size(max = 60) String docNo) {
    }

    /** available：自有仓和这家受托厂寄存仓里的，减去待签批的退回和没发料的返工单。problem 不为空的不能返工。 */
    public record Basis(Long batchId, String batchNo, String extBatchNo, String fgName, String unit, Long factoryId, String factoryName, LocalDate expDate,
                        BigDecimal available, String problem) {
    }

    @Transactional(readOnly = true)
    public Basis basis(Long batchId) {
        Batch b = batches.findById(batchId).orElseThrow(() -> BizException.notFound("批次"));
        Item fg = lookup.item(b.getItemId());
        Partner f = b.getPartnerId() == null ? null : lookup.partner(b.getPartnerId());
        String problem = problem(b);
        return new Basis(b.getId(), b.getBatchNo(), b.getExtBatchNo(), fg.getName(), fg.getUnit(), b.getPartnerId(), f == null ? null : f.getName(), b.getExpDate(),
                problem == null ? available(b, null) : BigDecimal.ZERO, problem);
    }

    @Transactional(readOnly = true)
    public List<MoView> pending() {
        return production.views(orders.findByApprovalStatusAndStatusOrderById(PoApproval.PENDING, MoStatus.PLANNED).stream().filter(MfgOrder::rework).toList());
    }

    /** 一段时间里下的返工单，导出用。 */
    @Transactional(readOnly = true)
    public List<MoView> between(LocalDate from, LocalDate to) {
        return production.views(orders.findByReworkOfBatchIdIsNotNullAndCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderById(from.atStartOfDay(), to.plusDays(1).atStartOfDay()));
    }

    /** 先锁被返工的批次：还能返工多少是算出来的，两个人同时下单会超。必须是事务第一句。 */
    @Transactional
    @LocksFirst
    public MoView create(CreateReq req) {
        Batch b = batches.lockById(req.batchId()).orElseThrow(() -> BizException.notFound("批次"));
        String problem = problem(b);
        if (problem != null) {
            throw new BizException(problem);
        }
        requireAvailable(b, req.qty(), null);
        LocalDate today = time.today();
        if (req.plannedDate() != null && req.plannedDate().isBefore(today)) {
            throw new BizException("计划日期不能早于今天");
        }
        Partner factory = lookup.partner(b.getPartnerId());
        boolean isOwn = factory.getKind() == PartnerKind.OWN_FACTORY;
        if (isOwn) {
            OwnProductionService.requireOn(own.current(), "下自产返工单");
        }
        Item fg = lookup.item(b.getItemId());
        MfgOrder source = orders.findByMoNo(b.getSourceNo()).orElseThrow(() -> BizException.notFound("原生产单"));
        String note = production.requireOrderable(factory, fg, source.getStage(), "下返工单") + production.contractNote(factory, fg, source.getStage(), "下返工单");
        MfgOrder mo = new MfgOrder();
        mo.setMoNo(docNo.next("MO", today));
        mo.setMoType(isOwn ? MoType.OWN : MoType.OEM);
        mo.setFactoryId(factory.getId());
        mo.setFgItemId(fg.getId());
        mo.setPlannedQty(req.qty());
        mo.setPlannedDate(req.plannedDate() == null ? today : req.plannedDate());
        mo.setFormulaVersionId(source.getFormulaVersionId());
        mo.setStage(source.getStage());
        mo.setBulkItemId(source.getBulkItemId());
        mo.setStatus(MoStatus.PLANNED);
        mo.setCreatedBy(currentUser.usernameOrSystem());
        mo.setCreatedAt(com.cosmetic.scm.oemcontract.OemContractTerms.stamp(time.now()));
        mo.setApprovalStatus(PoApproval.PENDING);
        mo.setApprovalReason(APPROVAL_REASON);
        if (!isOwn) {
            // 原批次没结算过加工费的，返工合格后按原来的加工费结算；结算过的，对账时不再算一次
            mo.setProcessingUnitFee(source.getProcessingUnitFee());
            mo.setProcessingBaseFee(source.getProcessingBaseFee());
            mo.setProcessingTaxRate(source.getProcessingTaxRate());
        }
        mo.setReworkOfBatchId(b.getId());
        mo.setReworkReason(req.reason().trim());
        mo.setReworkAssessment(req.assessment().trim());
        mo.setReworkPlan(req.plan().trim());
        mo.setReworkDocNo(req.docNo().trim());
        orders.save(mo);
        audit.log("新建返工单", mo.getMoNo(), fg.getName() + " 批次 " + b.getBatchNo() + " × " + plain(req.qty()) + "，" + factory.getName()
                + "，控制文件 " + mo.getReworkDocNo() + note + "，待质量部门批准", mo.getReworkReason());
        return view(mo);
    }

    /** 质量部门批准或退回，不能是下单人。退回的作废，改好后重新下。 */
    @Transactional
    @LocksFirst
    public MoView decide(Long moId, DecideReq req) {
        MfgOrder mo = orders.lockById(moId).filter(MfgOrder::rework).orElseThrow(() -> BizException.notFound("返工单"));
        if (mo.getApprovalStatus() != PoApproval.PENDING || mo.getStatus() != MoStatus.PLANNED) {
            throw new BizException(mo.getMoNo() + " " + (mo.getStatus() == MoStatus.CANCELLED ? mo.getStatus().getLabel() : mo.getApprovalStatus().getLabel()) + "，请刷新后再看");
        }
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(mo.getCreatedBy()) || signer.getUsername().equals(mo.getEditedBy())) {
            throw new BizException("批准人不能是下单人或改过这张单的人，请由另一位质量人员批准");
        }
        String note = req.trimmedNote();
        Batch b = batches.findById(mo.getReworkOfBatchId()).orElseThrow(() -> BizException.notFound("批次"));
        if (req.approve()) {
            String problem = problem(b);
            if (problem != null) {
                throw new BizException(problem);
            }
            requireAvailable(b, mo.getPlannedQty(), mo.getId());
            production.requireOrderable(lookup.partner(mo.getFactoryId()), lookup.item(mo.getFgItemId()), mo.getStage(), "批准返工单");
            mo.setApprovalStatus(PoApproval.APPROVED);
        } else {
            if (note == null) {
                throw new BizException("退回时请写明原因");
            }
            String reason = "质量部门退回：" + note;
            mo.setApprovalStatus(PoApproval.REJECTED);
            mo.setStatus(MoStatus.CANCELLED);
            mo.setCancelReason(reason.length() > 200 ? reason.substring(0, 200) : reason);
            mo.setCancelledBy(signer.getUsername());
            mo.setCancelledAt(time.now());
            production.closeFeeChange(mo, "返工单退回");
        }
        mo.setApprovedBy(signer.getUsername());
        mo.setApprovedAt(time.now());
        mo.setApprovalNote(note);
        orders.save(mo);
        audit.log(req.approve() ? "批准返工" : "退回返工单", mo.getMoNo(), "批次 " + b.getBatchNo() + " × " + plain(mo.getPlannedQty()) + "，下单人 " + mo.getCreatedBy()
                + "，控制文件 " + mo.getReworkDocNo(), note);
        return view(mo);
    }

    // ---------- 内部 ----------

    /** 这批能不能返工，不能的返回原因。 */
    private String problem(Batch b) {
        Partner f = b.getPartnerId() == null ? null : lookup.partner(b.getPartnerId());
        if (lookup.item(b.getItemId()).getItemType() == com.cosmetic.scm.domain.ItemType.SF) {
            return "批次 " + b.getBatchNo() + " 是半成品，不能下返工单，请退回受托厂或报废";
        }
        if (b.getSourceType() != SourceType.MO || f == null || (f.getKind() != PartnerKind.OEM && f.getKind() != PartnerKind.OWN_FACTORY)) {
            return "批次 " + b.getBatchNo() + " 不是自产或委托生产的成品，不能下返工单";
        }
        if (b.getStatus() != BatchStatus.REJECTED) {
            return "批次 " + b.getBatchNo() + " 当前为" + b.getStatus().getLabel() + "，判定不合格以后才能返工";
        }
        if (ShelfLife.isExpired(b.getExpDate(), time.today())) {
            return "批次 " + b.getBatchNo() + " 已过有效期，返工不能延长有效期，请退回受托厂或报废";
        }
        return null;
    }

    private BigDecimal available(Batch b, Long exceptMoId) {
        Set<Long> usable = warehouses.findByKind(WarehouseKind.OWN).stream().map(Warehouse::getId).collect(Collectors.toSet());
        warehouses.findFirstByKindAndPartnerIdOrderByIdAsc(WarehouseKind.OEM, b.getPartnerId()).map(Warehouse::getId).ifPresent(usable::add);
        BigDecimal onHand = stocks.findByBatchId(b.getId()).stream().filter(s -> usable.contains(s.getWarehouseId()))
                .map(com.cosmetic.scm.inventory.Stock::getQty).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal returning = returns.findByBatchIdInAndStatus(List.of(b.getId()), SupplierReturnStatus.PENDING).stream()
                .map(SupplierReturn::getQty).reduce(BigDecimal.ZERO, BigDecimal::add);
        // 已经发去返工、还记在单子上的，在寄存仓里也有库存，不能再返工一次
        BigDecimal reworking = production.inRework(b.getId(), exceptMoId);
        return onHand.subtract(returning).subtract(reworking).max(BigDecimal.ZERO);
    }

    private void requireAvailable(Batch b, BigDecimal qty, Long exceptMoId) {
        BigDecimal left = available(b, exceptMoId);
        if (qty.compareTo(left) > 0) {
            throw new BizException("批次 " + b.getBatchNo() + " 还能返工 " + plain(left) + "（自有仓和受托厂寄存仓的库存，减去待签批的退回和其他返工单）");
        }
    }

    private MoView view(MfgOrder mo) {
        return production.views(List.of(mo)).get(0);
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
