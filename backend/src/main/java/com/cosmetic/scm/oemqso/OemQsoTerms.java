package com.cosmetic.scm.oemqso;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.OemReportStatus;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.domain.rules.OemQsoRule;
import com.cosmetic.scm.domain.rules.OemQsoRule.Status;
import com.cosmetic.scm.domain.rules.OemQsoRule.Term;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.oemportal.OemReport;
import com.cosmetic.scm.oemportal.OemReportRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;

public final class OemQsoTerms {
    private OemQsoTerms() {}

    /** offlineId 不为空时，结果来自质量部门的线下登记。 */
    public record Review(Status status, String description, Long offlineId) {}

    public static Map<Long, List<Term>> load(OemQsoRepository records, Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return records.findByPartnerIdInAndVoidedFalse(ids).stream().collect(Collectors.groupingBy(
                OemQso::getPartnerId, Collectors.mapping(q -> new Term(q.getName(), q.getEffectiveFrom(),
                        q.getEffectiveTo(), q.isVoided()), Collectors.toList())));
    }

    public static Review review(List<Term> terms, OemReport report) {
        Status status = report == null ? Status.NOT_DECLARED : OemQsoRule.check(terms,
                report.isQsoReviewed(), report.getQsoReviewer(), report.getQsoReviewedDate());
        return new Review(status, status.getLabel(), null);
    }

    /** 申报里的声明优先；申报没有声明的才看线下登记（登记时也不允许覆盖申报里的声明）。 */
    public static Review review(List<Term> terms, OemReport report, OemQsoOffline offline) {
        if ((report != null && report.isQsoReviewed()) || offline == null) {
            return review(terms, report);
        }
        Status status = OemQsoRule.check(terms, true, offline.getReviewer(), offline.getReviewedDate());
        return new Review(status, status.getLabel() + "（质量部门按受托厂审核记录登记：" + offline.getReviewer()
                + " 于 " + offline.getReviewedDate() + " 审核，依据 " + offline.getEvidence() + "）", offline.getId());
    }

    /** 按批次返回，仅委托生产有结果，只认完工时采纳的申报。 */
    public static Map<Long, Review> forBatches(Collection<Batch> batches, MfgOrderRepository orders,
                                              OemReportRepository reports, OemQsoRepository records,
                                              OemQsoOfflineRepository offlines) {
        var nos = batches.stream().filter(b -> b.getSourceType() == SourceType.MO)
                .map(Batch::getSourceNo).collect(Collectors.toSet());
        if (nos.isEmpty()) return Map.of();
        var byNo = orders.findByMoNoIn(nos).stream().filter(m -> m.getMoType() == MoType.OEM)
                .collect(Collectors.toMap(MfgOrder::getMoNo, m -> m));
        if (byNo.isEmpty()) return Map.of();
        var terms = load(records, byNo.values().stream().map(MfgOrder::getFactoryId).collect(Collectors.toSet()));
        var accepted = reports.findByMoIdInAndStatus(byNo.values().stream().map(MfgOrder::getId).toList(),
                OemReportStatus.ACCEPTED).stream().filter(r -> r.getBatchId() != null).collect(Collectors.toMap(OemReport::getBatchId, r -> r, (a, b) -> b));
        var oemBatchIds = batches.stream().filter(b -> b.getSourceType() == SourceType.MO && byNo.containsKey(b.getSourceNo()))
                .map(Batch::getId).toList();
        var offline = offlines.findByBatchIdInAndVoidedFalse(oemBatchIds).stream()
                .collect(Collectors.toMap(OemQsoOffline::getBatchId, o -> o, (a, b) -> a.getId() > b.getId() ? a : b));
        Map<Long, Review> result = new HashMap<>();
        for (Batch b : batches) {
            MfgOrder mo = byNo.get(b.getSourceNo());
            if (mo != null && b.getSourceType() == SourceType.MO) {
                result.put(b.getId(), review(terms.getOrDefault(mo.getFactoryId(), List.of()), accepted.get(b.getId()),
                        offline.get(b.getId())));
            }
        }
        return result;
    }
}
