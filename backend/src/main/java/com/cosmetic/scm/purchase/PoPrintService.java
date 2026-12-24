package com.cosmetic.scm.purchase;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.SpecStatus;
import com.cosmetic.scm.domain.rules.PoApprovalRule;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.quality.QualitySpec;
import com.cosmetic.scm.quality.QualitySpecRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 发给供应商的采购单打印稿。没批准和取消的不能打印，免得供应商按没批准的单子备货。 */
@Service
@RequiredArgsConstructor
public class PoPrintService {

    private final PurchaseOrderRepository orders;
    private final PoLineRepository lines;
    private final QualitySpecRepository specs;
    private final MasterLookup lookup;

    /** specText：验收按哪一版质量标准，没有生效标准的为空。 */
    public record PrintLine(int lineNo, String itemCode, String itemName, String makerName, BigDecimal qty, String unit,
                            BigDecimal unitPrice, BigDecimal taxRate, BigDecimal amount, String specText) {
    }

    public record PrintView(String poNo, int revisionNo, LocalDate orderDate, LocalDateTime revisedAt, LocalDate expectedDate,
                            String supplierName, String supplierContact, String supplierAddress, String supplierTaxId,
                            String createdBy, String approvedBy, LocalDateTime approvedAt,
                            List<PrintLine> lines, BigDecimal totalAmount, boolean unpriced) {
    }

    @Transactional(readOnly = true)
    public PrintView print(Long poId) {
        PurchaseOrder po = orders.findById(poId).orElseThrow(() -> BizException.notFound("采购单"));
        if (po.getApprovalStatus() == PoApproval.PENDING) {
            throw new BizException("采购单 " + po.getPoNo() + " 还没审批，批准后才能打印");
        }
        if (po.getStatus() == PoStatus.CANCELLED) {
            throw new BizException("采购单 " + po.getPoNo() + " 已取消，不能打印");
        }
        // 变更时改成 0 的行已经不要了
        List<PoLine> own = lines.findByPoIdOrderByLineNo(poId).stream().filter(l -> l.getQty().signum() > 0).toList();
        Map<Long, QualitySpec> current = specs.findByItemIdInAndStatusIn(own.stream().map(PoLine::getItemId).toList(), List.of(SpecStatus.EFFECTIVE))
                .stream().collect(Collectors.toMap(QualitySpec::getItemId, s -> s, (a, b) -> a));
        List<PoApprovalRule.Line> amounts = PoApprovals.amounts(own);
        Partner s = lookup.partner(po.getSupplierId());
        return new PrintView(po.getPoNo(), po.getRevisionNo(), po.getOrderDate(), po.getRevisedAt(), po.getExpectedDate(),
                s.getName(), s.getContact(), s.getAddress(), s.getTaxId(), po.getCreatedBy(), po.getApprovedBy(), po.getApprovedAt(),
                own.stream().map(l -> {
                    Item i = lookup.item(l.getItemId());
                    QualitySpec spec = current.get(l.getItemId());
                    return new PrintLine(l.getLineNo(), i.getCode(), i.getName(), l.getMakerName(), l.getQty(), i.getUnit(), l.getUnitPrice(), l.getTaxRate(),
                            l.getUnitPrice() == null ? null : PoApprovalRule.total(List.of(new PoApprovalRule.Line(l.getQty(), l.getUnitPrice()))),
                            spec == null ? null : spec.getSpecNo() + " 第 " + spec.getVersionNo() + " 版");
                }).toList(), PoApprovalRule.total(amounts), PoApprovalRule.unpriced(amounts));
    }
}
