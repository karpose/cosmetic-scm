package com.cosmetic.scm.analytics;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.SupplyMode;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchGenealogy;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.GenealogyRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.MasterService;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.production.MoOutput;
import com.cosmetic.scm.production.MoOutputRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 生产批次实际成本核算：按已完工生产单汇总实际领料成本与委外加工费，
 * 计算实际单位成本、标准成本偏差率、异常分级与主要归因。仅限有价格权限的岗位访问。
 */
@Service
@RequiredArgsConstructor
public class BatchCostingService {

    private static final BigDecimal OVERRUN_THRESHOLD = BigDecimal.valueOf(5);
    private static final BigDecimal SAVING_THRESHOLD = BigDecimal.valueOf(-5);
    private static final BigDecimal LOW_YIELD_THRESHOLD = BigDecimal.valueOf(95);
    private static final BigDecimal HIGH_YIELD_THRESHOLD = BigDecimal.valueOf(102);

    private final MfgOrderRepository mfgOrders;
    private final MoOutputRepository moOutputs;
    private final GenealogyRepository genealogy;
    private final BatchRepository batches;
    private final MasterLookup lookup;
    private final MasterService master;

    public record BatchCostRow(Long moId, String moNo, String moTypeLabel, String factoryName,
                               String fgCode, String fgName, String outBatchNo, BigDecimal actualQty,
                               BigDecimal materialCost, BigDecimal processingCost, BigDecimal totalCost,
                               BigDecimal actualUnitCost, BigDecimal stdUnitCost, BigDecimal variancePct,
                               boolean costComplete, LocalDateTime completedAt,
                               BigDecimal yieldPct, BigDecimal varianceAmount,
                               String anomalyLevel, String anomalyLabel, String costDriver) {
    }

    public record BatchCostSummary(int totalBatches, int overrunCount, int savingCount,
                                   int normalCount, int incompleteCount,
                                   BigDecimal avgVariancePct, BigDecimal totalOverrunAmount,
                                   BigDecimal totalVarianceAmount) {
    }

    @Transactional(readOnly = true)
    public List<BatchCostRow> report() {
        // 分批完工的单子一批一行，还没结束的单子里已经入库的批次也算
        List<MfgOrder> done = mfgOrders.findByStatusInOrderByIdDesc(List.of(MoStatus.COMPLETED, MoStatus.ISSUED)).stream()
                .filter(m -> m.getActualQty() != null && m.getActualQty().signum() > 0)
                .toList();
        if (done.isEmpty()) {
            return List.of();
        }
        Map<Long, List<MoOutput>> outputs = moOutputs.byOrder(done.stream().map(MfgOrder::getId).toList());
        List<Long> outBatchIds = outputs.values().stream().flatMap(List::stream).map(MoOutput::getBatchId).toList();
        if (outBatchIds.isEmpty()) {
            return List.of();
        }
        // 每批用掉多少品牌供料看谱系，和这批的净领料一致；代采的料在加工费里
        Map<Long, List<BatchGenealogy>> usedByBatch = genealogy.findByChildBatchIdIn(outBatchIds).stream()
                .filter(g -> g.getSupplyMode() == SupplyMode.BRAND).collect(Collectors.groupingBy(BatchGenealogy::getChildBatchId));
        Map<Long, String> batchNos = batches.findAllById(outBatchIds).stream().collect(Collectors.toMap(Batch::getId, Batch::getBatchNo));
        Map<Long, Item> items = lookup.itemMap();
        Map<Long, Partner> partners = lookup.partnerMap();
        Map<Long, BigDecimal> stdCosts = master.unitCosts();

        // 分段委托：料体批次先算出自己的单位成本（原料加配制费），灌装的成品按它算
        Map<Long, BigDecimal> bulkUnit = new java.util.HashMap<>();
        done.stream().filter(MfgOrder::bulk).forEach(m -> outputs.getOrDefault(m.getId(), List.of()).forEach(o -> {
            BatchCostRow r = row(m, o, usedByBatch.getOrDefault(o.getBatchId(), List.of()), "-", items, partners, stdCosts, Map.of());
            if (r.costComplete()) {
                bulkUnit.put(o.getBatchId(), r.actualUnitCost());
            }
        }));

        List<BatchCostRow> rows = new ArrayList<>();
        for (MfgOrder m : done) {
            List<MoOutput> own = new ArrayList<>(outputs.getOrDefault(m.getId(), List.of()));
            java.util.Collections.reverse(own);
            for (MoOutput o : own) {
                rows.add(row(m, o, usedByBatch.getOrDefault(o.getBatchId(), List.of()), batchNos.getOrDefault(o.getBatchId(), "-"), items, partners, stdCosts, bulkUnit));
            }
        }
        return rows;
    }

    private static BatchCostRow row(MfgOrder m, MoOutput o, List<BatchGenealogy> used, String outBatchNo, Map<Long, Item> items, Map<Long, Partner> partners,
                                    Map<Long, BigDecimal> stdCosts, Map<Long, BigDecimal> bulkUnit) {
        Item fg = items.get(m.getFgItemId());
        Partner f = partners.get(m.getFactoryId());
        BigDecimal matCost = BigDecimal.ZERO;
        boolean complete = true;
        for (BatchGenealogy g : used) {
            Item mat = items.get(g.getItemId());
            // 返工用的是原来那批成品，按成品的估值算；料体按那一批的实际单位成本，期初的料体没有就按估值
            BigDecimal cost = mat == null ? null : mat.getItemType() == com.cosmetic.scm.domain.ItemType.SF ? bulkUnit.getOrDefault(g.getParentBatchId(), stdCosts.get(g.getItemId())) : g.getItemId().equals(m.getFgItemId()) ? stdCosts.get(g.getItemId()) : mat.getStdCost();
            if (cost == null) {
                complete = false;
            } else {
                matCost = matCost.add(g.getQty().multiply(cost));
            }
        }
        matCost = matCost.setScale(2, RoundingMode.HALF_UP);
        // 加工费和单位成本按入库数量：受托厂留样不计加工费，成本摊到品牌方实际收到的数量上
        BigDecimal received = o.getReceivedQty();
        BigDecimal procCost = (m.getMoType() == MoType.OEM && m.getProcessingUnitFee() != null)
                ? m.getProcessingUnitFee().multiply(received).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        BigDecimal total = matCost.add(procCost);
        BigDecimal unit = total.divide(received, 4, RoundingMode.HALF_UP);
        BigDecimal std = stdCosts.get(m.getFgItemId());
        BigDecimal varPct = (std != null && std.signum() > 0)
                ? unit.subtract(std).multiply(BigDecimal.valueOf(100)).divide(std, 1, RoundingMode.HALF_UP)
                : null;
        // 收率按整张单算，没结束的先不算
        BigDecimal yieldPct = m.getStatus() == MoStatus.COMPLETED && m.getPlannedQty().signum() > 0
                ? m.getActualQty().multiply(BigDecimal.valueOf(100)).divide(m.getPlannedQty(), 1, RoundingMode.HALF_UP)
                : null;
        BigDecimal varAmount = (std != null && std.signum() > 0)
                ? total.subtract(std.multiply(received)).setScale(2, RoundingMode.HALF_UP)
                : null;

        String anomalyLevel;
        String anomalyLabel;
        String costDriver;
        if (!complete || varPct == null) {
            anomalyLevel = "INCOMPLETE";
            anomalyLabel = "数据不全";
            costDriver = !complete ? "部分物料缺标准成本" : "成品未设标准成本";
        } else if (varPct.compareTo(OVERRUN_THRESHOLD) > 0) {
            anomalyLevel = "OVERRUN";
            anomalyLabel = "超标(>5%)";
            if (yieldPct != null && yieldPct.compareTo(LOW_YIELD_THRESHOLD) < 0) {
                costDriver = "收率偏低(" + yieldPct + "%)";
            } else if (procCost.signum() > 0 && procCost.multiply(BigDecimal.valueOf(100)).compareTo(total.multiply(BigDecimal.valueOf(30))) >= 0) {
                costDriver = "委外加工费占比偏高";
            } else {
                costDriver = "领料超耗/单耗偏高";
            }
        } else if (varPct.compareTo(SAVING_THRESHOLD) < 0) {
            anomalyLevel = "SAVING";
            anomalyLabel = "节约(<-5%)";
            costDriver = (yieldPct != null && yieldPct.compareTo(HIGH_YIELD_THRESHOLD) >= 0)
                    ? "收率优于计划(" + yieldPct + "%)"
                    : "领料节约/单耗优化";
        } else {
            anomalyLevel = "NORMAL";
            anomalyLabel = "正常";
            costDriver = "成本受控";
        }

        return new BatchCostRow(m.getId(), m.getMoNo(), m.getMoType().getLabel(),
                f == null ? "-" : f.getName(), fg.getCode(), fg.getName(), outBatchNo,
                o.getActualQty(), matCost, procCost, total, unit, std, varPct, complete, o.getCreatedAt(),
                yieldPct, varAmount, anomalyLevel, anomalyLabel, costDriver);
    }

    @Transactional(readOnly = true)
    public BatchCostSummary summary() {
        List<BatchCostRow> rows = report();
        int overrun = 0;
        int saving = 0;
        int normal = 0;
        int incomplete = 0;
        BigDecimal sumVarPct = BigDecimal.ZERO;
        int varCount = 0;
        BigDecimal totalOverrun = BigDecimal.ZERO;
        BigDecimal totalVariance = BigDecimal.ZERO;
        for (BatchCostRow r : rows) {
            switch (r.anomalyLevel()) {
                case "OVERRUN" -> {
                    overrun++;
                    if (r.varianceAmount() != null && r.varianceAmount().signum() > 0) {
                        totalOverrun = totalOverrun.add(r.varianceAmount());
                    }
                }
                case "SAVING" -> saving++;
                case "NORMAL" -> normal++;
                default -> incomplete++;
            }
            if (r.costComplete() && r.variancePct() != null) {
                sumVarPct = sumVarPct.add(r.variancePct());
                varCount++;
            }
            if (r.costComplete() && r.varianceAmount() != null) {
                totalVariance = totalVariance.add(r.varianceAmount());
            }
        }
        BigDecimal avgVarPct = varCount > 0
                ? sumVarPct.divide(BigDecimal.valueOf(varCount), 1, RoundingMode.HALF_UP)
                : null;
        return new BatchCostSummary(rows.size(), overrun, saving, normal, incomplete, avgVarPct,
                totalOverrun.setScale(2, RoundingMode.HALF_UP),
                totalVariance.setScale(2, RoundingMode.HALF_UP));
    }
}
