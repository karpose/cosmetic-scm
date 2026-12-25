package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.OemReportStatus;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.rules.DeliveryRule;
import com.cosmetic.scm.domain.rules.FactoryScore;
import com.cosmetic.scm.domain.rules.SupplierScore;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.oemportal.OemProgress;
import com.cosmetic.scm.oemportal.OemProgressRepository;
import com.cosmetic.scm.oemportal.OemReport;
import com.cosmetic.scm.oemportal.OemReportRepository;
import com.cosmetic.scm.qms.SupplierAudit;
import com.cosmetic.scm.qms.SupplierAuditRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 受托厂绩效：成品合格、交付、用料、审核合成一个分（{@link FactoryScore}），承诺兑现、延期、申报退回和收率只作参考。
 * 默认近 12 个月。只读，不拦下单，不给受托厂看；不带金额，也不列出具体物料。
 */
@Service
@RequiredArgsConstructor
public class FactoryPerformance {

    private final MfgOrderRepository orders;
    private final MoOutputRepository outputs;
    private final OemProgressRepository progress;
    private final OemReportRepository reports;
    private final SupplierAuditRepository audits;
    private final ProductionService production;
    private final MasterLookup lookup;
    private final TimeProvider time;

    /**
     * judged 是已经放行或判不合格的成品批次，加上整批报废的单子（scrapped）；due 是已完工的和超期没完工的（overdueOpen）。
     * promised、promiseKept：完工的单子里有过承诺的、按第一次承诺算兑现了的。
     */
    public record Row(Long factoryId, String code, String name, boolean qualified, long judged, long failed, long scrapped, BigDecimal passRatePct,
                      long due, long onTime, long overdueOpen, BigDecimal onTimeRatePct, long measured, long overused, BigDecimal overuseRatePct,
                      long promised, long promiseKept, long delays, long returnedReports, BigDecimal avgYieldPct,
                      LocalDate lastAuditDate, String lastAuditLabel, Integer score, String grade) {
    }

    @Transactional(readOnly = true)
    public List<Row> report(LocalDate from, LocalDate to) {
        LocalDate today = time.today();
        LocalDate end = to == null || to.isAfter(today) ? today : to;
        LocalDate start = from == null ? end.minusMonths(12) : from;
        if (start.isAfter(end)) {
            throw new BizException("开始日期不能晚于结束日期");
        }
        LocalDateTime a = start.atStartOfDay();
        LocalDateTime b = end.plusDays(1).atStartOfDay();

        Map<Long, Map<BatchStatus, Long>> batches = new HashMap<>();
        for (Object[] r : outputs.countByFactoryAndStatus(a, b)) {
            batches.computeIfAbsent((Long) r[0], k -> new HashMap<>()).put((BatchStatus) r[1], ((Number) r[2]).longValue());
        }
        Map<Long, Long> scrapped = countByFactory(orders.findByMoTypeAndScrappedAtGreaterThanEqualAndScrappedAtLessThan(MoType.OEM, a, b));
        List<MfgOrder> doneList = orders.findByMoTypeAndCompletedAtGreaterThanEqualAndCompletedAtLessThan(MoType.OEM, a, b).stream()
                .filter(m -> m.getStatus() == MoStatus.COMPLETED).toList();
        Map<Long, List<MfgOrder>> done = doneList.stream().collect(Collectors.groupingBy(MfgOrder::getFactoryId));
        // 超期没完工的只有“到今天为止”才有意义，看以前的期间时不算
        Map<Long, Long> overdue = end.isBefore(today) ? Map.of()
                : countByFactory(orders.findByMoTypeAndStatusIn(MoType.OEM, List.of(MoStatus.PLANNED, MoStatus.ISSUED)).stream()
                        .filter(m -> m.visibleToFactory() && !DeliveryRule.onTime(m.getPlannedDate(), today)).toList());
        Set<Long> measured = new HashSet<>();
        Set<Long> overused = new HashSet<>();
        for (ProductionService.MaterialVarianceRow v : production.varianceOf(doneList)) {
            measured.add(v.moId());
            if (FactoryScore.overused(v.variancePct())) {
                overused.add(v.moId());
            }
        }
        List<OemProgress> late = progress.findByPromiseDateIsNotNullAndCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderById(a, b).stream()
                .filter(p -> p.getDelayCause() != null).toList();
        List<OemReport> returned = reports.findByStatusAndReviewedAtGreaterThanEqualAndReviewedAtLessThan(OemReportStatus.RETURNED, a, b);
        Map<Long, Long> factoryOf = orders.findAllById(Stream.concat(late.stream().map(OemProgress::getMoId), returned.stream().map(OemReport::getMoId)).distinct().toList())
                .stream().collect(Collectors.toMap(MfgOrder::getId, MfgOrder::getFactoryId));
        Map<Long, Long> delays = late.stream().collect(Collectors.groupingBy(p -> factoryOf.get(p.getMoId()), Collectors.counting()));
        Map<Long, Long> returns = returned.stream().collect(Collectors.groupingBy(r -> factoryOf.get(r.getMoId()), Collectors.counting()));
        Map<Long, SupplierAudit> audit = audits.findLatestPerPartner().stream().collect(Collectors.toMap(SupplierAudit::getPartnerId, x -> x));

        List<Row> rows = new ArrayList<>();
        for (Partner f : lookup.partnerMap().values()) {
            if (f.getKind() != PartnerKind.OEM) {
                continue;
            }
            Long id = f.getId();
            Map<BatchStatus, Long> bs = batches.getOrDefault(id, Map.of());
            long scrap = scrapped.getOrDefault(id, 0L);
            long failed = bs.getOrDefault(BatchStatus.REJECTED, 0L) + scrap;
            long judged = bs.getOrDefault(BatchStatus.RELEASED, 0L) + failed;
            List<MfgOrder> mine = done.getOrDefault(id, List.of());
            long open = overdue.getOrDefault(id, 0L);
            long due = mine.size() + open;
            long onTime = mine.stream().filter(m -> DeliveryRule.onTime(m.getPlannedDate(), m.getCompletedAt().toLocalDate())).count();
            long compared = mine.stream().filter(m -> measured.contains(m.getId())).count();
            long over = mine.stream().filter(m -> overused.contains(m.getId())).count();
            List<MfgOrder> promised = mine.stream().filter(m -> m.getFirstPromisedDate() != null).toList();
            long kept = promised.stream().filter(m -> DeliveryRule.onTime(m.getFirstPromisedDate(), m.getCompletedAt().toLocalDate())).count();
            SupplierAudit last = audit.get(id);
            SupplierScore.Result score = FactoryScore.of(judged, failed, due, onTime, compared, over,
                    last == null ? null : SupplierScore.AuditLevel.valueOf(last.getResult().name()));
            rows.add(new Row(id, f.getCode(), f.getName(), f.isQualified(), judged, failed, scrap, pct(judged - failed, judged),
                    due, onTime, open, pct(onTime, due), compared, over, pct(over, compared), promised.size(), kept,
                    delays.getOrDefault(id, 0L), returns.getOrDefault(id, 0L), averageYield(mine),
                    last == null ? null : last.getAuditDate(), last == null ? null : last.getResult().getLabel(),
                    score == null ? null : score.score(), score == null ? null : score.grade()));
        }
        rows.sort(Comparator.comparing(Row::score, Comparator.nullsLast(Comparator.reverseOrder())).thenComparing(Row::code));
        return rows;
    }

    /** 提前结束的单子没做够计划数量，不是收率低，不算。 */
    private static BigDecimal averageYield(List<MfgOrder> list) {
        List<BigDecimal> ys = list.stream().filter(m -> m.getFinishNote() == null && m.getActualQty() != null)
                .map(m -> m.getActualQty().multiply(BigDecimal.valueOf(100)).divide(m.getPlannedQty(), 4, RoundingMode.HALF_UP)).toList();
        return ys.isEmpty() ? null : ys.stream().reduce(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal.valueOf(ys.size()), 1, RoundingMode.HALF_UP);
    }

    private static Map<Long, Long> countByFactory(Collection<MfgOrder> list) {
        return list.stream().collect(Collectors.groupingBy(MfgOrder::getFactoryId, Collectors.counting()));
    }

    private static BigDecimal pct(long part, long total) {
        return total == 0 ? null : BigDecimal.valueOf(part * 100).divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP);
    }
}
