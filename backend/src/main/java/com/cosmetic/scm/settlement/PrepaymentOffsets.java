package com.cosmetic.scm.settlement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.rules.PrepaymentRule;
import com.cosmetic.scm.purchase.PoLine;
import com.cosmetic.scm.purchase.PoLineRepository;
import com.cosmetic.scm.security.CurrentUser;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

/**
 * 预付款抵扣对账单。抵扣记一条 PREPAY 付款，对账单的已付金额跟着加，所以未付、账龄、现金流都不用另算。
 * 锁顺序：对账单 → 预付款。
 */
@Component
@RequiredArgsConstructor
class PrepaymentOffsets {

    static final String TYPE = "PREPAY";

    private final SupplierPrepaymentRepository prepayments;
    private final SupplierPaymentRepository payments;
    private final SupplierStatementLineRepository lines;
    private final PoLineRepository poLines;
    private final CurrentUser currentUser;
    private final TimeProvider time;

    /** 审批对账单时调用：对账单里那几张单付过的预付款自动抵掉。返回抵扣了哪几笔，写审计用。 */
    String offsetOnApproval(SupplierStatement st) {
        if (st.outstandingAmount().signum() <= 0) {
            return "";
        }
        List<SupplierPrepayment> open = prepayments.lockWithBalance(st.getSupplierId());
        if (open.isEmpty()) {
            return "";
        }
        Map<Long, BigDecimal> use = suggest(st, open);
        StringBuilder text = new StringBuilder();
        for (SupplierPrepayment p : open) {
            BigDecimal amount = use.get(p.getId());
            if (amount != null) {
                apply(st, p, amount);
                text.append(", 抵扣预付款 ").append(p.getPrepayNo()).append(' ').append(amount.toPlainString());
            }
        }
        return text.toString();
    }

    /** 每笔建议抵多少：只用这张对账单里有的采购单、委托单付过的。 */
    Map<Long, BigDecimal> suggest(SupplierStatement st, List<SupplierPrepayment> open) {
        List<SupplierStatementLine> all = lines.findByStatementIdInOrderById(List.of(st.getId()));
        Map<Long, Long> poOf = poLines.findAllById(all.stream().map(SupplierStatementLine::getPoLineId).filter(Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(PoLine::getId, PoLine::getPoId));
        Map<String, BigDecimal> byOrder = new HashMap<>();
        for (SupplierStatementLine l : all) {
            if (l.getPoLineId() != null || l.getMfgOrderId() != null) {
                byOrder.merge(SupplierPrepayment.orderKey(l.getPoLineId() == null ? null : poOf.get(l.getPoLineId()), l.getMfgOrderId()), l.getAmount(), BigDecimal::add);
            }
        }
        // 这张对账单已经抵过的，从对应单子的金额里减掉
        Map<Long, BigDecimal> used = used(st.getId());
        prepayments.findAllById(used.keySet()).forEach(p -> byOrder.merge(p.orderKey(), used.get(p.getId()).negate(), BigDecimal::add));
        return PrepaymentRule.allocate(st.outstandingAmount(), byOrder,
                open.stream().map(p -> new PrepaymentRule.Available(p.getId(), p.orderKey(), p.balance())).toList());
    }

    void apply(SupplierStatement st, SupplierPrepayment p, BigDecimal amount) {
        record(st, p, amount);
        p.setUsedAmount(p.getUsedAmount().add(amount));
        prepayments.save(p);
        st.setPaidAmount(st.getPaidAmount().add(amount));
        if (st.outstandingAmount().signum() == 0) {
            st.setStatus(com.cosmetic.scm.domain.StatementStatus.PAID);
        }
    }

    /** 撤回审批时调用：抵扣的放回预付款余额，另记一条负数，原来那条不删。 */
    String release(SupplierStatement st) {
        Map<Long, BigDecimal> used = used(st.getId());
        if (used.isEmpty()) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        for (SupplierPrepayment p : prepayments.lockByIds(used.keySet())) {
            BigDecimal amount = used.get(p.getId());
            record(st, p, amount.negate());
            p.setUsedAmount(p.getUsedAmount().subtract(amount));
            prepayments.save(p);
            st.setPaidAmount(st.getPaidAmount().subtract(amount));
            text.append(", 放回预付款 ").append(p.getPrepayNo()).append(' ').append(amount.toPlainString());
        }
        return text.toString();
    }

    /** 真正收付过的钱，不含预付款抵扣。 */
    boolean cashMoved(Long statementId) {
        return payments.findByStatementIdInOrderById(List.of(statementId)).stream().anyMatch(p -> !TYPE.equals(p.getPaymentType()));
    }

    private Map<Long, BigDecimal> used(Long statementId) {
        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        payments.findByStatementIdInOrderById(List.of(statementId)).stream().filter(p -> TYPE.equals(p.getPaymentType()))
                .forEach(p -> out.merge(p.getPrepaymentId(), p.getAmount(), BigDecimal::add));
        out.values().removeIf(v -> v.signum() == 0);
        return out;
    }

    private void record(SupplierStatement st, SupplierPrepayment p, BigDecimal amount) {
        LocalDate today = time.today();
        SupplierPayment x = new SupplierPayment();
        x.setStatementId(st.getId());
        x.setPrepaymentId(p.getId());
        x.setPaymentType(TYPE);
        x.setPayDate(today);
        x.setAmount(amount);
        x.setReferenceNo(p.getPrepayNo());
        x.setCreatedBy(currentUser.usernameOrSystem());
        x.setCreatedAt(time.now());
        payments.save(x);
    }
}
