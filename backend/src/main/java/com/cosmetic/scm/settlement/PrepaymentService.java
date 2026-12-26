package com.cosmetic.scm.settlement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.PrepaymentStatus;
import com.cosmetic.scm.domain.StatementStatus;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.purchase.PurchaseOrderRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;
import com.cosmetic.scm.settlement.PrepaymentOrders.Order;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 预付款：采购按采购单或委托单申请，另一位财务签批后登记付款；对账单审批时自动抵扣（{@link PrepaymentOffsets}），
 * 用不完的登记对方退回。只做业务台账，实际付款在银行或财务系统完成。
 */
@Service
@RequiredArgsConstructor
public class PrepaymentService {

    private final SupplierPrepaymentRepository prepayments;
    private final SupplierPaymentRepository payments;
    private final SupplierStatementRepository statements;
    private final PrepaymentOrders orders;
    private final PrepaymentOffsets offsets;
    private final SettlementService settlement;
    private final PurchaseOrderRepository purchaseOrders;
    private final MfgOrderRepository mfgOrders;
    private final MasterLookup lookup;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    /** poId 和 moId 二选一。 */
    public record CreateReq(Long poId, Long moId,
                            @NotNull(message = "请填写预付金额") @Positive(message = "预付金额要大于 0")
                            @Digits(integer = 14, fraction = 2, message = "金额最多 2 位小数") BigDecimal amount,
                            @NotNull(message = "请选择约定付款日期") LocalDate dueOn,
                            @NotBlank(message = "请写明付款约定") @Size(max = 300) String terms) {
    }

    public record ApproveReq(@NotBlank(message = "请输入签批密码") String password) {
    }

    public record CancelReq(@NotBlank(message = "请填写作废原因") @Size(max = 300) String reason) {
    }

    /** 预付款一次付清，不填金额；要分几次付的分开申请。 */
    public record PayReq(@NotNull(message = "请选择付款日期") LocalDate payDate, @Size(max = 60) String referenceNo) {
    }

    public record RefundReq(@NotNull(message = "请选择退回日期") LocalDate refundDate,
                            @NotNull(message = "请填写退回金额") @Positive(message = "退回金额要大于 0")
                            @Digits(integer = 14, fraction = 2, message = "金额最多 2 位小数") BigDecimal amount,
                            @Size(max = 60) String referenceNo) {
    }

    public record OffsetReq(@NotNull(message = "请选择预付款") Long prepaymentId,
                            @NotNull(message = "请填写抵扣金额") @Positive(message = "抵扣金额要大于 0")
                            @Digits(integer = 14, fraction = 2, message = "金额最多 2 位小数") BigDecimal amount) {
    }

    /** 能申请预付款的单子。blocked 不为空的现在不能申请。 */
    public record OrderOption(Long poId, Long moId, String orderNo, String statusLabel, String goods, BigDecimal orderAmount, BigDecimal prepaid, BigDecimal available, String blocked) {
    }

    public record RecordView(String type, String typeLabel, LocalDate date, BigDecimal amount, String statementNo, String referenceNo, String createdBy, LocalDateTime createdAt) {
    }

    /** leftOver：单子已经结束、没有货款可抵，还有余额。blocked：还没付，单子却不用付了，应作废。 */
    public record PrepaymentView(Long id, String prepayNo, Long partnerId, String partnerName, Long poId, Long moId, String orderNo, String orderStatusLabel, String goods, BigDecimal orderAmount,
                                 BigDecimal amount, String terms, LocalDate dueOn, boolean overdue, PrepaymentStatus status, String statusLabel,
                                 BigDecimal usedAmount, BigDecimal refundedAmount, BigDecimal balance, LocalDate paidOn, boolean leftOver, String blocked,
                                 String createdBy, LocalDateTime createdAt, String approvedBy, LocalDateTime approvedAt,
                                 String cancelledBy, String cancelReason, List<RecordView> records) {
    }

    /** 对账单能抵的预付款。suggested 是审批时会自动抵的，别的单子的为 0，要抵请财务手工选。 */
    public record OffsetOption(Long prepaymentId, String prepayNo, String orderNo, LocalDate paidOn, BigDecimal balance, BigDecimal suggested) {
    }

    @Transactional(readOnly = true)
    public List<PrepaymentView> list() {
        return views(prepayments.findTop300ByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<PrepaymentView> listAll() {
        return views(prepayments.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<OrderOption> orders(Long partnerId) {
        Partner p = lookup.partnerMap().get(partnerId);
        if (p == null || p.getKind() != PartnerKind.SUPPLIER && p.getKind() != PartnerKind.OEM) {
            throw BizException.notFound("供应商或受托厂");
        }
        List<Order> open = orders.open(partnerId, p.getKind() == PartnerKind.OEM);
        Map<String, BigDecimal> committed = orders.committed(open);
        return open.stream().map(o -> {
            BigDecimal used = committed.getOrDefault(o.key(), BigDecimal.ZERO);
            return new OrderOption(o.poId(), o.moId(), o.no(), o.statusLabel(), o.goods(), o.amount(), used,
                    o.amount() == null ? null : o.amount().subtract(used).max(BigDecimal.ZERO), o.blocked());
        }).toList();
    }

    /** 还能预付多少是算出来的，所以先锁采购单或委托单，和同时提交的另一笔、改价改数量互斥。必须是事务第一句。 */
    @LocksFirst
    @Transactional
    public PrepaymentView create(CreateReq req) {
        if ((req.poId() == null) == (req.moId() == null)) {
            throw new BizException("请选择一张采购单或委托单");
        }
        Order o = req.poId() != null ? orders.of(purchaseOrders.lockById(req.poId()).orElseThrow(() -> BizException.notFound("采购单")))
                : orders.of(mfgOrders.lockById(req.moId()).filter(m -> m.getMoType() == MoType.OEM).orElseThrow(() -> BizException.notFound("委托单")));
        if (o.blocked() != null) {
            throw new BizException(o.blocked());
        }
        if (req.dueOn().isBefore(time.today())) {
            throw new BizException("约定付款日期不能早于今天");
        }
        BigDecimal used = orders.committed(List.of(o)).getOrDefault(o.key(), BigDecimal.ZERO);
        if (used.add(req.amount()).compareTo(o.amount()) > 0) {
            throw new BizException(o.no() + " 合计 " + o.amount().toPlainString() + "，已申请预付 " + used.toPlainString() + "，最多还能预付 "
                    + o.amount().subtract(used).max(BigDecimal.ZERO).toPlainString());
        }
        SupplierPrepayment p = new SupplierPrepayment();
        p.setPrepayNo(docNo.next("PP", time.today()));
        p.setPartnerId(o.partnerId());
        p.setPoId(o.poId());
        p.setMoId(o.moId());
        p.setAmount(req.amount());
        p.setTerms(req.terms().trim());
        p.setDueOn(req.dueOn());
        p.setStatus(PrepaymentStatus.PENDING);
        p.setCreatedBy(currentUser.usernameOrSystem());
        p.setCreatedAt(time.now());
        prepayments.save(p);
        audit.logMoney("申请预付款", p.getPrepayNo(), describe(p, o) + "，约定 " + p.getDueOn() + " 付款", p.getTerms());
        return view(p);
    }

    /** 财务签批：不能是申请人。单子这时可能已经取消或改小，再核对一次。 */
    @LocksFirst
    @Transactional
    public PrepaymentView approve(Long id, ApproveReq req) {
        SupplierPrepayment p = locked(id);
        require(p, PrepaymentStatus.PENDING, "审批");
        Order o = payableOrder(p);
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(p.getCreatedBy())) {
            throw new BizException("审批人不能是申请人，请由另一位财务签批");
        }
        p.setStatus(PrepaymentStatus.APPROVED);
        p.setApprovedBy(signer.getUsername());
        p.setApprovedAt(time.now());
        prepayments.save(p);
        audit.logMoney("审批预付款", p.getPrepayNo(), describe(p, o));
        return view(p);
    }

    @LocksFirst
    @Transactional
    public PrepaymentView pay(Long id, PayReq req) {
        SupplierPrepayment p = locked(id);
        require(p, PrepaymentStatus.APPROVED, "登记付款");
        Order o = payableOrder(p);
        if (req.payDate().isAfter(time.today()) || req.payDate().isBefore(p.getApprovedAt().toLocalDate())) {
            throw new BizException("付款日期要在审批那天（" + p.getApprovedAt().toLocalDate() + "）到今天之间");
        }
        record(p, "PAY", req.payDate(), p.getAmount(), req.referenceNo());
        p.setStatus(PrepaymentStatus.PAID);
        p.setPaidOn(req.payDate());
        prepayments.save(p);
        audit.logMoney("登记预付款付款", p.getPrepayNo(), describe(p, o) + "，付款日期 " + req.payDate());
        return view(p);
    }

    /** 付款前都能作废，财务不同意的也走这里。 */
    @LocksFirst
    @Transactional
    public PrepaymentView cancel(Long id, CancelReq req) {
        SupplierPrepayment p = locked(id);
        if (p.getStatus() != PrepaymentStatus.PENDING && p.getStatus() != PrepaymentStatus.APPROVED) {
            throw new BizException(p.getPrepayNo() + " " + p.statusLabel() + "，不能作废"
                    + (p.getStatus() == PrepaymentStatus.PAID ? "。钱已经付出去了，对方退回时请登记退回" : ""));
        }
        p.setStatus(PrepaymentStatus.CANCELLED);
        p.setCancelledBy(currentUser.usernameOrSystem());
        p.setCancelledAt(time.now());
        p.setCancelReason(req.reason().trim());
        prepayments.save(p);
        audit.logMoney("作废预付款", p.getPrepayNo(), describe(p, order(p)), p.getCancelReason());
        return view(p);
    }

    /** 登记对方退回的预付款。 */
    @LocksFirst
    @Transactional
    public PrepaymentView refund(Long id, RefundReq req) {
        SupplierPrepayment p = locked(id);
        require(p, PrepaymentStatus.PAID, "登记退回");
        if (req.refundDate().isAfter(time.today()) || req.refundDate().isBefore(p.getPaidOn())) {
            throw new BizException("退回日期要在付款那天（" + p.getPaidOn() + "）到今天之间");
        }
        if (req.amount().compareTo(p.balance()) > 0) {
            throw new BizException("退回金额 " + req.amount().toPlainString() + " 超过 " + p.getPrepayNo() + " 的余额 " + p.balance().toPlainString());
        }
        record(p, "REFUND", req.refundDate(), req.amount().negate(), req.referenceNo());
        p.setRefundedAmount(p.getRefundedAmount().add(req.amount()));
        prepayments.save(p);
        audit.logMoney("登记预付款退回", p.getPrepayNo(), describe(p, order(p)) + "，退回 " + req.amount().toPlainString() + "，余额 " + p.balance().toPlainString());
        return view(p);
    }

    /** 这张对账单能抵哪些预付款：审批前看会自动抵多少，审批后手工补抵。 */
    @Transactional(readOnly = true)
    public List<OffsetOption> forStatement(Long statementId) {
        SupplierStatement st = statements.findById(statementId).orElseThrow(() -> BizException.notFound("对账单"));
        if (st.outstandingAmount().signum() <= 0) {
            return List.of();
        }
        List<SupplierPrepayment> open = prepayments.findWithBalance(st.getSupplierId());
        if (open.isEmpty()) {
            return List.of();
        }
        Map<Long, BigDecimal> use = offsets.suggest(st, open);
        Map<String, Order> byKey = orders.of(open);
        return open.stream().map(p -> new OffsetOption(p.getId(), p.getPrepayNo(), byKey.get(p.orderKey()).no(), p.getPaidOn(), p.balance(), use.getOrDefault(p.getId(), BigDecimal.ZERO))).toList();
    }

    /** 手工抵扣：审批以后才付的预付款，或别的单子用不完的余额。 */
    @LocksFirst
    @Transactional
    public SettlementService.StatementView offset(Long statementId, OffsetReq req) {
        SupplierStatement st = statements.lockById(statementId).orElseThrow(() -> BizException.notFound("对账单"));
        if (st.getStatus() != StatementStatus.APPROVED || st.outstandingAmount().signum() <= 0) {
            throw new BizException("对账单 " + st.getStatementNo() + " " + st.statusLabel() + "，只有已审批、还没付清的才能抵扣预付款");
        }
        settlement.requireStillReleased(st);
        SupplierPrepayment p = prepayments.lockById(req.prepaymentId()).filter(x -> x.getPartnerId().equals(st.getSupplierId())).orElseThrow(() -> BizException.notFound("预付款"));
        require(p, PrepaymentStatus.PAID, "抵扣");
        BigDecimal most = p.balance().min(st.outstandingAmount());
        if (req.amount().compareTo(most) > 0) {
            throw new BizException("最多能抵 " + most.toPlainString() + "：" + p.getPrepayNo() + " 余额 " + p.balance().toPlainString() + "，对账单未付 " + st.outstandingAmount().toPlainString());
        }
        offsets.apply(st, p, req.amount());
        statements.save(st);
        audit.logMoney("预付款抵扣货款", st.getStatementNo(), lookup.partner(st.getSupplierId()).getName() + "，" + p.getPrepayNo() + " 抵 " + req.amount().toPlainString()
                + "，还要付 " + st.outstandingAmount().toPlainString());
        return settlement.views(List.of(st)).get(0);
    }

    private SupplierPrepayment locked(Long id) {
        return prepayments.lockById(id).orElseThrow(() -> BizException.notFound("预付款"));
    }

    private static void require(SupplierPrepayment p, PrepaymentStatus need, String action) {
        if (p.getStatus() != need) {
            throw new BizException(p.getPrepayNo() + " " + p.statusLabel() + "，不能" + action);
        }
    }

    private Order order(SupplierPrepayment p) {
        return orders.of(List.of(p)).get(p.orderKey());
    }

    private Order payableOrder(SupplierPrepayment p) {
        Order o = order(p);
        if (o.blocked() != null) {
            throw new BizException(o.blocked() + "。请作废这笔预付款");
        }
        BigDecimal all = orders.committed(List.of(o)).get(o.key());
        if (all.compareTo(o.amount()) > 0) {
            throw new BizException(o.no() + " 改过数量或单价，现在合计 " + o.amount().toPlainString() + "，预付款合计 " + all.toPlainString() + " 已经超过。请作废后重新申请");
        }
        return o;
    }

    private void record(SupplierPrepayment p, String type, LocalDate date, BigDecimal amount, String reference) {
        SupplierPayment x = new SupplierPayment();
        x.setPrepaymentId(p.getId());
        x.setPaymentType(type);
        x.setPayDate(date);
        x.setAmount(amount);
        x.setReferenceNo(reference == null || reference.isBlank() ? null : reference.trim());
        x.setCreatedBy(currentUser.usernameOrSystem());
        x.setCreatedAt(time.now());
        payments.save(x);
    }

    private String describe(SupplierPrepayment p, Order o) {
        return lookup.partner(p.getPartnerId()).getName() + "，" + o.no() + "，预付 " + p.getAmount().toPlainString();
    }

    private PrepaymentView view(SupplierPrepayment p) {
        return views(List.of(p)).get(0);
    }

    private List<PrepaymentView> views(List<SupplierPrepayment> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<String, Order> byKey = orders.of(list);
        Set<Long> leftOver = orders.leftOver(list);
        Map<Long, List<SupplierPayment>> moves = payments.findByPrepaymentIdInOrderById(list.stream().map(SupplierPrepayment::getId).toList()).stream()
                .collect(Collectors.groupingBy(SupplierPayment::getPrepaymentId));
        Map<Long, String> statementNos = statementNos(moves.values().stream().flatMap(Collection::stream).map(SupplierPayment::getStatementId).filter(Objects::nonNull).collect(Collectors.toSet()));
        LocalDate today = time.today();
        return list.stream().map(p -> {
            Order o = byKey.get(p.orderKey());
            boolean waiting = p.getStatus() == PrepaymentStatus.PENDING || p.getStatus() == PrepaymentStatus.APPROVED;
            return new PrepaymentView(p.getId(), p.getPrepayNo(), p.getPartnerId(), lookup.partner(p.getPartnerId()).getName(), p.getPoId(), p.getMoId(), o.no(), o.statusLabel(), o.goods(), o.amount(),
                    p.getAmount(), p.getTerms(), p.getDueOn(), waiting && p.getDueOn().isBefore(today), p.getStatus(), p.statusLabel(),
                    p.getUsedAmount(), p.getRefundedAmount(), p.balance(), p.getPaidOn(), leftOver.contains(p.getId()), waiting ? o.blocked() : null,
                    p.getCreatedBy(), p.getCreatedAt(), p.getApprovedBy(), p.getApprovedAt(), p.getCancelledBy(), p.getCancelReason(),
                    moves.getOrDefault(p.getId(), List.of()).stream().map(m -> new RecordView(m.getPaymentType(), label(m), m.getPayDate(), m.getAmount().abs(),
                            m.getStatementId() == null ? null : statementNos.get(m.getStatementId()), m.getStatementId() == null ? m.getReferenceNo() : null, m.getCreatedBy(), m.getCreatedAt())).toList());
        }).toList();
    }

    private static String label(SupplierPayment m) {
        if (m.getStatementId() != null) {
            return m.getAmount().signum() < 0 ? "撤回抵扣" : "抵扣货款";
        }
        return "REFUND".equals(m.getPaymentType()) ? "对方退回" : "付款";
    }

    private Map<Long, String> statementNos(Set<Long> ids) {
        return ids.isEmpty() ? Map.of() : statements.findAllById(new HashSet<>(ids)).stream().collect(Collectors.toMap(SupplierStatement::getId, SupplierStatement::getStatementNo));
    }
}
