package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.PriceChangeStatus;
import com.cosmetic.scm.domain.StatementStatus;
import com.cosmetic.scm.domain.rules.PriceRaiseRule;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.production.ProductionService.MoView;
import com.cosmetic.scm.purchase.PurchaseRule;
import com.cosmetic.scm.purchase.PurchaseRuleRepository;
import com.cosmetic.scm.purchase.PurchaseRuleService;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;
import com.cosmetic.scm.settlement.SupplierStatementLineRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 委外加工费。第一次录入和往下改直接生效；往上改时先存成申请，由另一个有采购价格权限的人输入密码签批后才写到委托单上，
 * 否则一个采购可以自己抬加工费、自己生成对账单。累计抬高的金额没超过“采购规则”免签额度的不用签批（默认不免签）。
 * 对照的基准是最近一次录入、调低或签批同意的加工费，分几次小额抬价也按累计算。
 */
@Service
@RequiredArgsConstructor
public class ProcessingFeeService {

    private static final BigDecimal DEFAULT_TAX_RATE = new BigDecimal("13.00");

    private final MfgOrderRepository orders;
    private final MoFeeChangeRepository changes;
    private final SupplierStatementLineRepository statementLines;
    private final PurchaseRuleRepository rules;
    private final ProductionService production;
    private final MasterLookup lookup;
    private final SignatureService signature;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final TimeProvider time;

    public record SetFeeReq(@NotNull(message = "请填写单位加工费") @Positive(message = "加工费要大于 0")
                            @Digits(integer = 14, fraction = 4, message = "加工费最多 14 位整数、4 位小数") BigDecimal processingUnitFee,
                            @DecimalMin(value = "0", message = "税率不能为负")
                            @DecimalMax(value = "100", message = "税率不能超过 100")
                            @Digits(integer = 3, fraction = 2, message = "税率最多 2 位小数") BigDecimal processingTaxRate,
                            @Size(max = 300) String reason) {
    }

    /** approve=false 是退回，要写说明；申请人自己退回就是撤回。 */
    public record DecideReq(@NotNull(message = "请选择同意或退回") Boolean approve,
                            @Size(max = 300) String note,
                            @NotBlank(message = "请输入签批密码") String password) {
    }

    public record FeeChangeView(Long id, Long moId, String moNo, String factoryName, String fgName, BigDecimal qty,
                                BigDecimal oldFee, BigDecimal oldTaxRate, BigDecimal baseFee, BigDecimal unitFee, BigDecimal taxRate,
                                String reason, String requestedBy, LocalDateTime requestedAt) {
    }

    /** change 不为空表示加工费没有改，已提交等另一个人签批。 */
    public record SetFeeResult(MoView order, FeeChangeView change) {
    }

    @Transactional
    @LocksFirst
    public SetFeeResult setFee(Long moId, SetFeeReq req) {
        MfgOrder mo = orders.lockById(moId).orElseThrow(() -> BizException.notFound("生产单"));
        requireEditable(mo);
        if (changes.existsByMoIdAndStatus(moId, PriceChangeStatus.PENDING)) {
            throw new BizException(mo.getMoNo() + " 有待签批的加工费改价申请，请先签批或退回");
        }
        String reason = blankToNull(req.reason());
        Partner f = lookup.partner(mo.getFactoryId());
        BigDecimal rate = req.processingTaxRate() != null ? req.processingTaxRate()
                : f.getDefaultTaxRate() != null ? f.getDefaultTaxRate() : DEFAULT_TAX_RATE;
        BigDecimal current = mo.getProcessingUnitFee();
        BigDecimal fee = req.processingUnitFee();
        if (current != null && current.compareTo(fee) == 0 && mo.getProcessingTaxRate() != null && mo.getProcessingTaxRate().compareTo(rate) == 0) {
            return new SetFeeResult(view(moId), null);
        }
        if (current != null && reason == null) {
            throw new BizException("修改已有加工费要写明原因");
        }
        BigDecimal base = mo.getProcessingBaseFee() == null ? current : mo.getProcessingBaseFee();
        String free = "";
        if (current != null && fee.compareTo(current) > 0) {
            PurchaseRule rule = rules.current();
            List<PriceRaiseRule.Line> after = List.of(new PriceRaiseRule.Line(quantity(mo), fee, base));
            if (!PriceRaiseRule.withinFree(after, rule.getRaiseFreeMode(), rule.getRaiseFreeValue())) {
                return new SetFeeResult(view(moId), request(mo, f, base, fee, rate, reason));
            }
            free = "；比原加工费累计多付 " + plain(PriceRaiseRule.excess(after)) + " 元，在免签额度内（" + PurchaseRuleService.text(rule) + "），没有另行签批";
        } else {
            base = base == null ? fee : base.min(fee);
        }
        audit.logMoney("设置委外加工费", mo.getMoNo(), f.getName() + " " + apply(mo, fee, rate, base) + free, reason);
        return new SetFeeResult(view(moId), null);
    }

    @Transactional(readOnly = true)
    public List<FeeChangeView> pending() {
        return views(changes.findByStatusOrderById(PriceChangeStatus.PENDING));
    }

    @Transactional
    public MoView decide(Long changeId, DecideReq req) {
        Long moId = changes.findMoIdById(changeId).orElseThrow(() -> BizException.notFound("加工费改价申请"));
        MfgOrder mo = orders.lockById(moId).orElseThrow(() -> BizException.notFound("生产单"));
        MoFeeChange c = changes.findById(changeId).orElseThrow(() -> BizException.notFound("加工费改价申请"));
        if (c.getStatus() != PriceChangeStatus.PENDING) {
            throw new BizException("这份加工费改价申请" + c.getStatus().getLabel() + "，不能重复签批");
        }
        AppUser signer = signature.verify(req.password());
        boolean own = signer.getUsername().equals(c.getRequestedBy());
        String note = blankToNull(req.note());
        String detail;
        if (req.approve()) {
            if (own) {
                throw new BizException("签批人不能是申请人，请由另一位有采购价格权限的同事签批");
            }
            requireEditable(mo);
            detail = apply(mo, c.getUnitFee(), c.getTaxRate(), c.getUnitFee());
            c.setStatus(PriceChangeStatus.APPROVED);
        } else {
            if (note == null) {
                throw new BizException("退回时请写明原因");
            }
            detail = "加工费没有改";
            c.setStatus(PriceChangeStatus.REJECTED);
        }
        c.setDecidedBy(signer.getUsername());
        c.setDecidedAt(time.now());
        c.setDecisionNote(note);
        changes.save(c);
        audit.logMoney(req.approve() ? "签批加工费改价" : own ? "撤回加工费改价申请" : "退回加工费改价申请", mo.getMoNo(),
                detail + "，申请人 " + c.getRequestedBy() + "，申请原因：" + c.getReason(), note);
        return view(moId);
    }

    private FeeChangeView request(MfgOrder mo, Partner f, BigDecimal base, BigDecimal fee, BigDecimal rate, String reason) {
        MoFeeChange c = new MoFeeChange();
        c.setMoId(mo.getId());
        c.setStatus(PriceChangeStatus.PENDING);
        c.setOldFee(mo.getProcessingUnitFee());
        c.setOldTaxRate(mo.getProcessingTaxRate());
        c.setBaseFee(base);
        c.setUnitFee(fee);
        c.setTaxRate(rate);
        c.setReason(reason);
        c.setRequestedBy(currentUser.usernameOrSystem());
        c.setRequestedAt(time.now());
        changes.save(c);
        audit.logMoney("申请加工费改价", mo.getMoNo(), f.getName() + " " + describe(mo, fee, rate), reason);
        return views(List.of(c)).get(0);
    }

    private String apply(MfgOrder mo, BigDecimal fee, BigDecimal rate, BigDecimal base) {
        String detail = describe(mo, fee, rate);
        mo.setProcessingUnitFee(fee);
        mo.setProcessingTaxRate(rate);
        mo.setProcessingBaseFee(base);
        orders.save(mo);
        return detail;
    }

    private static String describe(MfgOrder mo, BigDecimal fee, BigDecimal rate) {
        return "加工费 " + (mo.getProcessingUnitFee() == null ? "未录入" : plain(mo.getProcessingUnitFee())) + " → " + plain(fee)
                + "（税率 " + plain(rate) + "%）";
    }

    private void requireEditable(MfgOrder mo) {
        if (mo.getMoType() != MoType.OEM) {
            throw new BizException("只有委托生产单需要维护加工费");
        }
        if (mo.getStatus() == MoStatus.CANCELLED || mo.getStatus() == MoStatus.SCRAPPED) {
            throw new BizException("生产单 " + mo.getMoNo() + (mo.getStatus() == MoStatus.CANCELLED ? " 已取消" : " 已整批报废") + "，不能改加工费");
        }
        if (statementLines.countBilledMfgOrder(mo.getId(), StatementStatus.CANCELLED) > 0) {
            throw new BizException("生产单 " + mo.getMoNo() + " 已进了对账单，不能改加工费。要改请先作废对账单");
        }
    }

    /** 加工费按入库数量计，没完工的（包括分批完工没结束的）按计划数量估。 */
    private static BigDecimal quantity(MfgOrder mo) {
        return mo.getStatus() != MoStatus.COMPLETED || mo.getReceivedQty() == null ? mo.getPlannedQty() : mo.getReceivedQty();
    }

    private MoView view(Long moId) {
        return production.detail(moId).mo();
    }

    private List<FeeChangeView> views(List<MoFeeChange> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, MfgOrder> mos = orders.findAllById(list.stream().map(MoFeeChange::getMoId).distinct().toList()).stream()
                .collect(Collectors.toMap(MfgOrder::getId, m -> m));
        return list.stream().map(c -> {
            MfgOrder mo = mos.get(c.getMoId());
            return new FeeChangeView(c.getId(), mo.getId(), mo.getMoNo(), lookup.partner(mo.getFactoryId()).getName(), lookup.item(mo.getFgItemId()).getName(),
                    quantity(mo), c.getOldFee(), c.getOldTaxRate(), c.getBaseFee(), c.getUnitFee(), c.getTaxRate(), c.getReason(),
                    c.getRequestedBy(), c.getRequestedAt());
        }).toList();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
