package com.cosmetic.scm.quality;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.InspectionStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.SpecStatus;
import com.cosmetic.scm.domain.rules.FactoryTestRule;
import com.cosmetic.scm.domain.rules.FactoryTestRule.Status;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 成品的出厂检验项目核对（检查要点附 2 第 13 项）：哪些成品没有质量标准或没标出出厂检验项目，待放行批次的检验有没有覆盖。
 * 只读，只依赖仓库接口，质量标准页、上市放行、总览共用。
 */
@Component
@RequiredArgsConstructor
public class FactoryTests {

    private final QualitySpecRepository specs;
    private final QualitySpecLineRepository lines;
    private final BatchInspectionRepository inspections;
    private final BatchInspectionResultRepository results;
    private final BatchRepository batches;
    private final MfgOrderRepository orders;
    private final ItemRepository items;

    /** 弹窗显示用。 */
    public record Check(Status status, String description, List<String> missing) {
    }

    /**
     * 一个启用的成品。factoryTests：现行标准标出的出厂检验项目；pendingSpecNo：待签批的新版本，pendingMarked 表示它已经标出了出厂检验项目；
     * moNos、batchNos：没完工的生产单和待放行的批次；todo：还要去建标准或修订（待签批的版本已经标好的不算）。
     */
    public record ProductRow(Long itemId, String itemCode, String itemName, Status status, String statusLabel, Long specId, String specNo, Integer specVersion, int lineCount,
                             List<String> factoryTests, String pendingSpecNo, boolean pendingMarked, List<String> moNos, List<String> batchNos, boolean todo) {

        public boolean inUse() {
            return !moNos.isEmpty() || !batchNos.isEmpty();
        }
    }

    public record Overview(int total, long ok, long noSpec, long notMarked, long todo, List<ProductRow> rows) {
    }

    @Transactional(readOnly = true)
    public Overview overview() {
        List<ProductRow> rows = products();
        return new Overview(rows.size(), count(rows, Status.OK), count(rows, Status.NO_SPEC), count(rows, Status.NOT_MARKED), rows.stream().filter(ProductRow::todo).count(), rows);
    }

    /** 全部启用的成品：要处理的在前，其中正在生产或等放行的最前。 */
    @Transactional(readOnly = true)
    public List<ProductRow> products() {
        List<Item> fgs = items.findByItemTypeOrderByCode(ItemType.FG).stream().filter(Item::isActive).toList();
        if (fgs.isEmpty()) {
            return List.of();
        }
        List<Long> ids = fgs.stream().map(Item::getId).toList();
        List<QualitySpec> all = specs.findByItemIdInAndStatusIn(ids, List.of(SpecStatus.EFFECTIVE, SpecStatus.PENDING));
        Map<Long, QualitySpec> effective = byItem(all, SpecStatus.EFFECTIVE);
        Map<Long, QualitySpec> pending = byItem(all, SpecStatus.PENDING);
        Map<Long, List<QualitySpecLine>> bySpec = linesOf(all);
        Map<Long, List<String>> moNos = orders.findByFgItemIdInAndStatusInOrderByIdAsc(ids, List.of(MoStatus.PLANNED, MoStatus.ISSUED)).stream()
                .collect(Collectors.groupingBy(MfgOrder::getFgItemId, Collectors.mapping(MfgOrder::getMoNo, Collectors.toList())));
        Map<Long, List<String>> batchNos = batches.findByStatusInOrderByIdDesc(List.of(BatchStatus.PENDING_RELEASE)).stream()
                .collect(Collectors.groupingBy(Batch::getItemId, Collectors.mapping(Batch::getBatchNo, Collectors.toList())));
        return fgs.stream().map(i -> {
            QualitySpec s = effective.get(i.getId());
            QualitySpec p = pending.get(i.getId());
            List<QualitySpecLine> specLines = s == null ? List.of() : bySpec.getOrDefault(s.getId(), List.of());
            List<String> marked = factoryTests(specLines);
            Status st = FactoryTestRule.ofSpec(s != null, marked);
            boolean pendingMarked = p != null && !factoryTests(bySpec.getOrDefault(p.getId(), List.of())).isEmpty();
            return new ProductRow(i.getId(), i.getCode(), i.getName(), st, st.getLabel(), s == null ? null : s.getId(), s == null ? null : s.getSpecNo(),
                    s == null ? null : s.getVersionNo(), specLines.size(), marked, p == null ? null : p.getSpecNo(), pendingMarked,
                    moNos.getOrDefault(i.getId(), List.of()), batchNos.getOrDefault(i.getId(), List.of()), st != Status.OK && !pendingMarked);
        }).sorted(Comparator.comparing((ProductRow r) -> !r.todo()).thenComparing(r -> !r.inUse())).toList();
    }

    /** 成品批次 id → 按现行标准核对最近一次有效检验。调用方只传成品批次。 */
    @Transactional(readOnly = true)
    public Map<Long, Check> forBatches(Collection<Batch> fgBatches) {
        if (fgBatches.isEmpty()) {
            return Map.of();
        }
        Map<Long, QualitySpec> effective = byItem(specs.findByItemIdInAndStatusIn(fgBatches.stream().map(Batch::getItemId).distinct().toList(),
                List.of(SpecStatus.EFFECTIVE)), SpecStatus.EFFECTIVE);
        Map<Long, List<QualitySpecLine>> bySpec = linesOf(effective.values());
        Map<Long, BatchInspection> last = new HashMap<>();
        inspections.findByBatchIdInAndStatus(fgBatches.stream().map(Batch::getId).toList(), InspectionStatus.VALID)
                .forEach(i -> last.merge(i.getBatchId(), i, (a, b) -> a.getId() >= b.getId() ? a : b));
        Map<Long, List<BatchInspectionResult>> byInspection = last.isEmpty() ? Map.of()
                : results.findByInspectionIdIn(last.values().stream().map(BatchInspection::getId).toList()).stream().collect(Collectors.groupingBy(BatchInspectionResult::getInspectionId));
        // 检验可能是按旧版标准做的，项目名称要从当时那一版取
        Map<Long, String> names = new HashMap<>();
        lines.findAllById(byInspection.values().stream().flatMap(List::stream).map(BatchInspectionResult::getSpecLineId).distinct().toList())
                .forEach(l -> names.put(l.getId(), l.getName()));
        Map<Long, Check> out = new LinkedHashMap<>();
        for (Batch b : fgBatches) {
            QualitySpec s = effective.get(b.getItemId());
            BatchInspection i = last.get(b.getId());
            List<String> tested = i == null ? List.of() : byInspection.getOrDefault(i.getId(), List.of()).stream().map(r -> names.get(r.getSpecLineId())).toList();
            FactoryTestRule.Result r = FactoryTestRule.check(s != null, s == null ? List.of() : factoryTests(bySpec.getOrDefault(s.getId(), List.of())), tested);
            out.put(b.getId(), new Check(r.status(), r.description(), r.missing()));
        }
        return out;
    }

    private Map<Long, List<QualitySpecLine>> linesOf(Collection<QualitySpec> of) {
        return of.isEmpty() ? Map.of() : lines.findBySpecIdIn(of.stream().map(QualitySpec::getId).toList()).stream().collect(Collectors.groupingBy(QualitySpecLine::getSpecId));
    }

    private static Map<Long, QualitySpec> byItem(Collection<QualitySpec> list, SpecStatus status) {
        return list.stream().filter(s -> s.getStatus() == status).collect(Collectors.toMap(QualitySpec::getItemId, Function.identity(), (a, b) -> a.getVersionNo() >= b.getVersionNo() ? a : b));
    }

    private static List<String> factoryTests(List<QualitySpecLine> specLines) {
        return specLines.stream().filter(QualitySpecLine::isFactoryTest).sorted(Comparator.comparing(QualitySpecLine::getLineNo)).map(QualitySpecLine::getName).toList();
    }

    private static long count(List<ProductRow> rows, Status st) {
        return rows.stream().filter(r -> r.status() == st).count();
    }
}
