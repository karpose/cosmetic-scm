package com.cosmetic.scm.settlement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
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
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.FeeKind;
import com.cosmetic.scm.domain.FeeStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.purchase.PurchaseOrder;
import com.cosmetic.scm.purchase.PurchaseOrderRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 采购杂费：运费、模具费、制版费等不对应批次的费用。货款有收货和检验可以核对，杂费没有，所以要另一位财务签批，
 * 审批后由 {@link SettlementService} 放进这家单位的下一张对账单，确认、发票、付款都走对账单。
 */
@Service
@RequiredArgsConstructor
public class PurchaseFeeService {

    private final PurchaseFeeRepository fees;
    private final SupplierStatementRepository statements;
    private final PurchaseOrderRepository purchaseOrders;
    private final MfgOrderRepository mfgOrders;
    private final MasterLookup lookup;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    /** poId、moId 选填，最多一个。 */
    public record CreateReq(@NotNull(message = "请选择付给哪家单位") Long partnerId,
                            @NotNull(message = "请选择费用种类") FeeKind kind,
                            @NotNull(message = "请填写费用金额") @Positive(message = "费用金额要大于 0")
                            @Digits(integer = 14, fraction = 2, message = "金额最多 2 位小数") BigDecimal amount,
                            @NotNull(message = "请填写税率，没有税的填 0") @DecimalMin(value = "0", message = "税率不能为负") @DecimalMax(value = "100", message = "税率不能超过 100")
                            @Digits(integer = 3, fraction = 2, message = "税率最多 2 位小数") BigDecimal taxRate,
                            @NotNull(message = "请选择发生日期") LocalDate incurredOn,
                            @NotBlank(message = "请写明费用内容") @Size(max = 200, message = "费用内容最多 200 个字") String description,
                            Long poId, Long moId) {
    }

    public record ApproveReq(@NotBlank(message = "请输入签批密码") String password) {
    }

    public record CancelReq(@NotBlank(message = "请填写作废原因") @Size(max = 300) String reason) {
    }

    /** 可以关联的采购单、委托单。 */
    public record OrderOption(Long poId, Long moId, String orderNo, String partnerName, String statusLabel) {
    }

    /** similar：待审批时，同一家、同一种类里可能重复的其他杂费单号。 */
    public record FeeView(Long id, String feeNo, Long partnerId, String partnerName, FeeKind kind, String kindLabel, BigDecimal amount, BigDecimal taxRate,
                          LocalDate incurredOn, String description, String orderNo, String orderPartnerName, String orderStatusLabel,
                          FeeStatus status, String statusLabel, String statementNo, List<String> similar,
                          String createdBy, LocalDateTime createdAt, String approvedBy, LocalDateTime approvedAt,
                          String cancelledBy, String cancelReason) {
    }

    @Transactional(readOnly = true)
    public List<FeeView> list() {
        return views(fees.findTop300ByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<FeeView> listAll() {
        return views(fees.findAllByOrderByIdDesc());
    }

    /** 不写单号时先给这家单位自己的单子；没有的（物流公司、检测机构）给最近的全部单子。写了单号按单号找，不限单位。 */
    @Transactional(readOnly = true)
    public List<OrderOption> orders(Long partnerId, String keyword) {
        payee(partnerId);
        String key = keyword == null ? "" : keyword.trim();
        if (key.isEmpty()) {
            List<OrderOption> own = options(purchaseOrders.findTop50BySupplierIdOrderByIdDesc(partnerId), mfgOrders.findTop50ByFactoryIdAndMoTypeOrderByIdDesc(partnerId, MoType.OEM));
            if (!own.isEmpty()) {
                return own;
            }
        }
        return options(purchaseOrders.findTop50ByPoNoContainingOrderByIdDesc(key), mfgOrders.findTop50ByMoTypeAndMoNoContainingOrderByIdDesc(MoType.OEM, key));
    }

    @Transactional
    public FeeView create(CreateReq req) {
        Partner p = payee(req.partnerId());
        if (req.incurredOn().isAfter(time.today())) {
            throw new BizException("发生日期不能晚于今天，还没发生的费用到时再登记");
        }
        if (req.poId() != null && req.moId() != null) {
            throw new BizException("采购单和委托单只能关联一张");
        }
        if (req.poId() != null && !purchaseOrders.existsById(req.poId())) {
            throw BizException.notFound("采购单");
        }
        if (req.moId() != null && mfgOrders.findById(req.moId()).filter(m -> m.getMoType() == MoType.OEM).isEmpty()) {
            throw BizException.notFound("委托单");
        }
        PurchaseFee f = new PurchaseFee();
        f.setFeeNo(docNo.next("PF", time.today()));
        f.setPartnerId(p.getId());
        f.setKind(req.kind());
        f.setAmount(req.amount());
        f.setTaxRate(req.taxRate());
        f.setIncurredOn(req.incurredOn());
        f.setDescription(req.description().trim());
        f.setPoId(req.poId());
        f.setMoId(req.moId());
        f.setStatus(FeeStatus.PENDING);
        f.setCreatedBy(currentUser.usernameOrSystem());
        f.setCreatedAt(time.now());
        fees.save(f);
        FeeView v = view(f);
        audit.logMoney("登记杂费", f.getFeeNo(), describe(v), f.getDescription());
        return v;
    }

    /** 财务签批：不能是登记人，没有开关。 */
    @LocksFirst
    @Transactional
    public FeeView approve(Long id, ApproveReq req) {
        PurchaseFee f = locked(id);
        if (f.getStatus() != FeeStatus.PENDING) {
            throw new BizException(f.getFeeNo() + " " + f.statusLabel() + "，不能审批，请刷新后再看");
        }
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(f.getCreatedBy())) {
            throw new BizException("审批人不能是登记人，请由另一位财务签批");
        }
        f.setStatus(FeeStatus.APPROVED);
        f.setApprovedBy(signer.getUsername());
        f.setApprovedAt(time.now());
        fees.save(f);
        FeeView v = view(f);
        audit.logMoney("审批杂费", f.getFeeNo(), describe(v));
        return v;
    }

    /** 没进对账单的都能作废，财务不同意的也走这里。进了对账单的先作废对账单。 */
    @LocksFirst
    @Transactional
    public FeeView cancel(Long id, CancelReq req) {
        PurchaseFee f = locked(id);
        if (f.getStatus() == FeeStatus.CANCELLED) {
            throw new BizException(f.getFeeNo() + " 已作废");
        }
        if (f.getStatementId() != null) {
            throw new BizException(f.getFeeNo() + " 已经在对账单里，要作废请先作废对账单");
        }
        f.setStatus(FeeStatus.CANCELLED);
        f.setCancelledBy(currentUser.usernameOrSystem());
        f.setCancelledAt(time.now());
        f.setCancelReason(req.reason().trim());
        fees.save(f);
        FeeView v = view(f);
        audit.logMoney("作废杂费", f.getFeeNo(), describe(v), f.getCancelReason());
        return v;
    }

    private PurchaseFee locked(Long id) {
        return fees.lockById(id).orElseThrow(() -> BizException.notFound("杂费"));
    }

    private Partner payee(Long id) {
        Partner p = lookup.partnerMap().get(id);
        if (p == null || p.getKind() != PartnerKind.SUPPLIER && p.getKind() != PartnerKind.OEM) {
            throw BizException.notFound("供应商或受托厂");
        }
        return p;
    }

    private static String describe(FeeView v) {
        return v.partnerName() + "，" + v.kindLabel() + " " + v.amount().toPlainString() + "，发生日期 " + v.incurredOn() + (v.orderNo() == null ? "" : "，关联 " + v.orderNo());
    }

    private List<OrderOption> options(List<PurchaseOrder> pos, List<MfgOrder> mos) {
        Map<Long, Partner> pm = lookup.partnerMap();
        List<OrderOption> out = new ArrayList<>();
        pos.forEach(o -> out.add(new OrderOption(o.getId(), null, o.getPoNo(), pm.get(o.getSupplierId()).getName(), o.getStatus().getLabel())));
        mos.forEach(o -> out.add(new OrderOption(null, o.getId(), o.getMoNo(), pm.get(o.getFactoryId()).getName(), o.getStatus().getLabel())));
        return out;
    }

    private FeeView view(PurchaseFee f) {
        return views(List.of(f)).get(0);
    }

    private List<FeeView> views(List<PurchaseFee> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, OrderOption> pos = options(purchaseOrders.findAllById(ids(list, PurchaseFee::getPoId)), List.of()).stream().collect(Collectors.toMap(OrderOption::poId, Function.identity()));
        Map<Long, OrderOption> mos = options(List.of(), mfgOrders.findAllById(ids(list, PurchaseFee::getMoId))).stream().collect(Collectors.toMap(OrderOption::moId, Function.identity()));
        Map<Long, String> nos = statements.findAllById(ids(list, PurchaseFee::getStatementId)).stream().collect(Collectors.toMap(SupplierStatement::getId, SupplierStatement::getStatementNo));
        List<PurchaseFee> pending = list.stream().filter(f -> f.getStatus() == FeeStatus.PENDING).toList();
        List<PurchaseFee> others = pending.isEmpty() ? List.of() : fees.findByPartnerIdInAndStatusNotOrderById(ids(pending, PurchaseFee::getPartnerId), FeeStatus.CANCELLED);
        return list.stream().map(f -> {
            OrderOption o = f.getPoId() != null ? pos.get(f.getPoId()) : f.getMoId() != null ? mos.get(f.getMoId()) : null;
            return new FeeView(f.getId(), f.getFeeNo(), f.getPartnerId(), pm.get(f.getPartnerId()).getName(), f.getKind(), f.getKind().getLabel(), f.getAmount(), f.getTaxRate(),
                    f.getIncurredOn(), f.getDescription(), o == null ? null : o.orderNo(), o == null ? null : o.partnerName(), o == null ? null : o.statusLabel(),
                    f.getStatus(), f.statusLabel(), f.getStatementId() == null ? null : nos.get(f.getStatementId()),
                    f.getStatus() != FeeStatus.PENDING ? List.of() : others.stream().filter(x -> similar(f, x)).map(PurchaseFee::getFeeNo).toList(),
                    f.getCreatedBy(), f.getCreatedAt(), f.getApprovedBy(), f.getApprovedAt(), f.getCancelledBy(), f.getCancelReason());
        }).toList();
    }

    /** 可能登记重了：同一家、同一种类，关联同一张单，或者金额和发生日期都一样。 */
    private static boolean similar(PurchaseFee f, PurchaseFee x) {
        if (x.getId().equals(f.getId()) || !x.getPartnerId().equals(f.getPartnerId()) || x.getKind() != f.getKind()) {
            return false;
        }
        boolean sameOrder = f.getPoId() != null && f.getPoId().equals(x.getPoId()) || f.getMoId() != null && f.getMoId().equals(x.getMoId());
        return sameOrder || x.getAmount().compareTo(f.getAmount()) == 0 && x.getIncurredOn().equals(f.getIncurredOn());
    }

    private static List<Long> ids(List<PurchaseFee> list, Function<PurchaseFee, Long> of) {
        return list.stream().map(of).filter(Objects::nonNull).distinct().toList();
    }
}
