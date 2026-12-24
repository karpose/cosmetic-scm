package com.cosmetic.scm.analytics;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.SupplierReturnStatus;
import com.cosmetic.scm.domain.rules.SupplierScore;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.purchase.PoShipmentRepository;
import com.cosmetic.scm.purchase.PurchaseOrderRepository;
import com.cosmetic.scm.qms.SupplierAudit;
import com.cosmetic.scm.qms.SupplierAuditRepository;
import com.cosmetic.scm.sourcing.SupplierPriceRepository;
import com.cosmetic.scm.supplierreturn.SupplierReturnRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 与供应商审核共用评分：来料按批次生产日期，交货按首次承诺日（未承诺看期望日），审核取最近一次结论。
 * 默认从 12 个月前起算，未选结束日期时也计入提前到齐的采购单。收货异议和退供只作参考，不扣分。
 * 不返回任何价格或金额。
 */
@Service
@RequiredArgsConstructor
public class SupplierPerformanceService {

    private final MasterLookup lookup;
    private final BatchRepository batches;
    private final PurchaseOrderRepository purchaseOrders;
    private final PoShipmentRepository shipments;
    private final SupplierReturnRepository returns;
    private final SupplierPriceRepository supplierPrices;
    private final SupplierAuditRepository audits;
    private final TimeProvider time;

    public record SupplierPerfRow(Long supplierId, String supplierCode, String supplierName, boolean qualified,
                                  int totalBatches, int releasedBatches, int rejectedBatches, BigDecimal passRatePct,
                                  int duePoCount, int onTimePoCount, BigDecimal onTimeRatePct,
                                  int receiptDisputeCount, int returnCount, int activeContractCount,
                                  Integer score, String grade) {
    }

    @Transactional(readOnly = true)
    public List<SupplierPerfRow> report(LocalDate from, LocalDate to) {
        LocalDate today = time.today();
        LocalDate start = from != null ? from : today.minusMonths(12);
        // 审核页没有日期上限。未选结束日期时用数据库支持的最大日期，避免漏掉提前到齐的单，导致两处评分不同。
        LocalDate until = to != null ? to : LocalDate.of(9999, 12, 31);
        LocalDate end = to != null ? to : today;
        LocalDateTime startAt = start.atStartOfDay();
        LocalDateTime endBefore = end.plusDays(1).atStartOfDay();

        // 都按期间和供应商在库里分组计数，不整表读取
        Map<Long, int[]> batchStats = new HashMap<>();
        for (Object[] r : batches.countBySupplierAndStatus(start, until)) {
            int n = ((Number) r[2]).intValue();
            int[] st = batchStats.computeIfAbsent((Long) r[0], k -> new int[3]);
            st[0] += n;
            if (r[1] == BatchStatus.RELEASED) {
                st[1] += n;
            } else if (r[1] == BatchStatus.REJECTED) {
                st[2] += n;
            }
        }

        Map<Long, int[]> poStats = new HashMap<>();
        for (Object[] r : purchaseOrders.deliveryStatsBetween(start, until, today,
                List.of(PoStatus.RECEIVED, PoStatus.CLOSED), PoStatus.RECEIVED, PoStatus.CANCELLED)) {
            poStats.put((Long) r[0], new int[] {((Number) r[1]).intValue(), ((Number) r[2]).intValue()});
        }
        Map<Long, SupplierAudit> latest = new HashMap<>();
        for (SupplierAudit audit : audits.findLatestPerPartner()) {
            latest.put(audit.getPartnerId(), audit);
        }

        Map<Long, Integer> disputes = new HashMap<>();
        for (Object[] r : shipments.countDisputesBySupplier(startAt, endBefore)) {
            disputes.put((Long) r[0], ((Number) r[1]).intValue());
        }

        Map<Long, Integer> returnCounts = new HashMap<>();
        for (Object[] r : returns.countBySupplier(SupplierReturnStatus.DONE, startAt, endBefore)) {
            returnCounts.put((Long) r[0], ((Number) r[1]).intValue());
        }

        Map<Long, Integer> contractCounts = new HashMap<>();
        supplierPrices.findByActiveTrue().stream()
                .filter(p -> p.isEffectiveOn(today))
                .forEach(p -> contractCounts.merge(p.getSupplierId(), 1, Integer::sum));

        List<SupplierPerfRow> rows = new ArrayList<>();
        for (Partner p : lookup.partnerMap().values()) {
            if (p.getKind() != PartnerKind.SUPPLIER) {
                continue;
            }
            int[] bs = batchStats.getOrDefault(p.getId(), new int[3]);
            int[] ps = poStats.getOrDefault(p.getId(), new int[2]);
            int disp = disputes.getOrDefault(p.getId(), 0);
            int rets = returnCounts.getOrDefault(p.getId(), 0);
            int contracts = contractCounts.getOrDefault(p.getId(), 0);

            BigDecimal passRate = bs[0] == 0 ? null : pct(bs[0] - bs[2], bs[0]);
            BigDecimal onTimeRate = ps[0] == 0 ? null : pct(ps[1], ps[0]);
            SupplierAudit last = latest.get(p.getId());
            SupplierScore.Result score = SupplierScore.of(bs[0], bs[2], ps[0], ps[1],
                    last == null ? null : SupplierScore.AuditLevel.valueOf(last.getResult().name()));
            rows.add(new SupplierPerfRow(p.getId(), p.getCode(), p.getName(), p.isQualified(),
                    bs[0], bs[1], bs[2], passRate, ps[0], ps[1], onTimeRate,
                    disp, rets, contracts, score == null ? null : score.score(), score == null ? null : score.grade()));
        }
        rows.sort(Comparator.comparing(SupplierPerfRow::score, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(SupplierPerfRow::supplierCode));
        return rows;
    }

    private static BigDecimal pct(int num, int den) {
        return BigDecimal.valueOf(num).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(den), 1, RoundingMode.HALF_UP);
    }
}
