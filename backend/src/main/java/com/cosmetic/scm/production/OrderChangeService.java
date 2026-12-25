package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.Qty;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.OemReportStatus;
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.domain.PoChangeStatus;
import com.cosmetic.scm.domain.rules.OemOrderRule;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.oemportal.OemReportRepository;
import com.cosmetic.scm.production.OrderApprovalService.DecideReq;
import com.cosmetic.scm.production.ProductionService.MoView;
import com.cosmetic.scm.purchase.PurchaseRuleRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 生产单变更：改计划数量、计划日期，每次生效都是新的一版，受托厂要重新确认。
 * 委托单加量后达到审批线的，另一个人批准后才生效，批准前照原来的内容执行。
 */
@Service
@RequiredArgsConstructor
public class OrderChangeService {

    private final MfgOrderRepository orders;
    private final MoChangeRepository changes;
    private final OemReportRepository reports;
    private final PurchaseRuleRepository rules;
    private final ProductionService production;
    private final MasterLookup lookup;
    private final SignatureService signature;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final TimeProvider time;

    /** 改完以后的数量和日期，没变的照填原值。 */
    public record ChangeReq(@NotNull(message = "请填写计划数量") @Positive(message = "计划数量要大于 0") @Qty BigDecimal plannedQty,
                            @NotNull(message = "请选择计划日期") LocalDate plannedDate,
                            @NotBlank(message = "请填写变更原因") @Size(max = 300) String reason) {
    }

    public record ChangeView(Long id, Long moId, String moNo, String factoryName, String fgName, PoChangeStatus status, String statusLabel,
                             BigDecimal oldQty, BigDecimal newQty, LocalDate oldDate, LocalDate newDate, String text, String reason,
                             String requestedBy, LocalDateTime requestedAt, String decidedBy, LocalDateTime decidedAt, String decisionNote, Integer revisionNo) {
    }

    /** applied=false 表示已提交，等另一个人审批。 */
    public record ChangeResult(MoView order, boolean applied) {
    }

    @Transactional(readOnly = true)
    public List<ChangeView> history(Long moId) {
        return views(changes.findByMoIdOrderByIdDesc(moId));
    }

    @Transactional(readOnly = true)
    public List<ChangeView> pending() {
        return views(changes.findByStatusOrderById(PoChangeStatus.PENDING));
    }

    /** 一段时间内申请的变更，导出用。 */
    @Transactional(readOnly = true)
    public List<ChangeView> between(LocalDate from, LocalDate to) {
        return views(changes.findByRequestedAtGreaterThanEqualAndRequestedAtLessThanOrderById(from.atStartOfDay(), to.plusDays(1).atStartOfDay()));
    }

    @Transactional
    @LocksFirst
    public ChangeResult change(Long moId, ChangeReq req) {
        MfgOrder mo = orders.lockById(moId).orElseThrow(() -> BizException.notFound("生产单"));
        requireOpen(mo);
        if (changes.existsByMoIdAndStatus(moId, PoChangeStatus.PENDING)) {
            throw new BizException(mo.getMoNo() + " 有待审批的变更，请先审批或撤回");
        }
        boolean sameQty = req.plannedQty().compareTo(mo.getPlannedQty()) == 0;
        if (sameQty && req.plannedDate().equals(mo.getPlannedDate())) {
            throw new BizException("计划数量和计划日期都没有变化");
        }
        MoChange c = new MoChange();
        c.setMoId(moId);
        c.setOldQty(mo.getPlannedQty());
        c.setNewQty(req.plannedQty());
        c.setOldDate(mo.getPlannedDate());
        c.setNewDate(req.plannedDate());
        c.setReason(req.reason().trim());
        c.setRequestedBy(currentUser.usernameOrSystem());
        c.setRequestedAt(time.now());
        String note = check(mo, c);

        // 待审批的委托单直接改，审批人批的是改完以后的内容
        boolean draft = mo.getApprovalStatus() == PoApproval.PENDING;
        if (!draft && mo.getMoType() == MoType.OEM
                && OemOrderRule.increaseNeedsApproval(pieces(mo, c.getOldQty()), pieces(mo, c.getNewQty()), rules.current().getOemApproveQty())) {
            c.setStatus(PoChangeStatus.PENDING);
            changes.save(c);
            audit.log("申请生产单变更", mo.getMoNo(), c.text() + note, c.getReason());
            return new ChangeResult(view(mo), false);
        }
        apply(mo, c);
        if (draft) {
            mo.setEditedBy(c.getRequestedBy());
            orders.save(mo);
        }
        audit.log("变更生产单", mo.getMoNo(), "第 " + mo.getRevisionNo() + " 版：" + c.text() + note, c.getReason());
        return new ChangeResult(view(mo), true);
    }

    /** 申请人自己退回就是撤回，不能自己批准。 */
    @Transactional
    public MoView decide(Long changeId, DecideReq req) {
        Long moId = changes.findMoIdById(changeId).orElseThrow(() -> BizException.notFound("生产单变更"));
        MfgOrder mo = orders.lockById(moId).orElseThrow(() -> BizException.notFound("生产单"));
        MoChange c = changes.findById(changeId).orElseThrow(() -> BizException.notFound("生产单变更"));
        if (c.getStatus() != PoChangeStatus.PENDING) {
            throw new BizException("这次变更" + c.getStatus().getLabel() + "，不能重复审批");
        }
        AppUser signer = signature.verify(req.password());
        boolean own = signer.getUsername().equals(c.getRequestedBy());
        String note = req.trimmedNote();
        c.setDecidedBy(signer.getUsername());
        c.setDecidedAt(time.now());
        c.setDecisionNote(note);
        if (req.approve()) {
            if (own) {
                throw new BizException("审批人不能是申请人，请由另一位生产或管理员账号审批");
            }
            requireOpen(mo);
            // 申请以后可能又完工了一批，受托厂的状态也可能变了，按现在的情况再核对一遍
            check(mo, c);
            apply(mo, c);
        } else {
            if (note == null) {
                throw new BizException("退回时请写明原因");
            }
            c.setStatus(PoChangeStatus.REJECTED);
            changes.save(c);
        }
        audit.log(req.approve() ? "批准生产单变更" : own ? "撤回生产单变更" : "退回生产单变更", mo.getMoNo(),
                (req.approve() ? "第 " + mo.getRevisionNo() + " 版：" : "") + c.text() + "，申请人 " + c.getRequestedBy() + "，申请原因：" + c.getReason(), note);
        return view(mo);
    }

    // ---------- 内部 ----------

    private static void requireOpen(MfgOrder mo) {
        if (mo.getStatus() != MoStatus.PLANNED && mo.getStatus() != MoStatus.ISSUED) {
            throw new BizException(mo.getMoNo() + " 当前为" + mo.getStatus().getLabel() + "，不能变更");
        }
    }

    /** 能不能这样改；加量按下单的规则再核对。返回写进审计的说明。 */
    private String check(MfgOrder mo, MoChange c) {
        if (!c.getNewDate().equals(c.getOldDate()) && c.getNewDate().isBefore(time.today())) {
            throw new BizException("计划日期不能早于今天");
        }
        int cmp = c.getNewQty().compareTo(mo.getPlannedQty());
        if (cmp == 0) {
            return "";
        }
        if (mo.rework()) {
            throw new BizException(mo.getMoNo() + " 是返工单，质量部门按这个数量批准的，不能改数量；要改的取消后重新下返工单");
        }
        if (mo.getMoType() == MoType.OWN && mo.getStatus() != MoStatus.PLANNED) {
            throw new BizException(mo.getMoNo() + " 已经发料，批生产记录按原来的数量固化了，不能再改计划数量；要加量请另下一张单");
        }
        OemOrderRule.qtyProblem(c.getNewQty(), mo.getActualQty()).ifPresent(p -> {
            throw new BizException(p);
        });
        if (reports.findFirstByMoIdAndStatus(mo.getId(), OemReportStatus.SUBMITTED).isPresent()) {
            throw new BizException("受托厂已经申报完工，正等着确认，请先登记入库或退回申报，再改计划数量");
        }
        if (cmp < 0) {
            return "";
        }
        var factory = lookup.partner(mo.getFactoryId());
        var fg = lookup.item(mo.getFgItemId());
        return production.requireOrderable(factory, fg, mo.getStage(), "加量") + production.contractNote(factory, fg, mo.getStage(), "加量");
    }

    private java.math.BigDecimal pieces(MfgOrder mo, java.math.BigDecimal qty) {
        return production.pieces(lookup.item(mo.getFgItemId()), qty);
    }

    private void apply(MfgOrder mo, MoChange c) {
        mo.setPlannedQty(c.getNewQty());
        mo.setPlannedDate(c.getNewDate());
        if (mo.getApprovalStatus() != PoApproval.PENDING) {
            mo.revise(time.now());
        }
        orders.save(mo);
        c.setStatus(PoChangeStatus.APPLIED);
        c.setRevisionNo(mo.getRevisionNo());
        changes.save(c);
    }

    private MoView view(MfgOrder mo) {
        return production.views(List.of(mo)).get(0);
    }

    private List<ChangeView> views(List<MoChange> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, MfgOrder> mos = orders.findAllById(list.stream().map(MoChange::getMoId).distinct().toList()).stream()
                .collect(Collectors.toMap(MfgOrder::getId, Function.identity()));
        return list.stream().map(c -> {
            MfgOrder mo = mos.get(c.getMoId());
            return new ChangeView(c.getId(), mo.getId(), mo.getMoNo(), lookup.partner(mo.getFactoryId()).getName(), lookup.item(mo.getFgItemId()).getName(),
                    c.getStatus(), c.getStatus().getLabel(), c.getOldQty(), c.getNewQty(), c.getOldDate(), c.getNewDate(), c.text(), c.getReason(),
                    c.getRequestedBy(), c.getRequestedAt(), c.getDecidedBy(), c.getDecidedAt(), c.getDecisionNote(), c.getRevisionNo());
        }).toList();
    }
}
