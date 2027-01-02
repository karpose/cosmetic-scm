package com.cosmetic.scm.planning;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.ShortCache;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.common.XlsxWriter;
import com.cosmetic.scm.planning.PlanningService.FgRow;
import com.cosmetic.scm.planning.PlanningService.MaterialReq;
import com.cosmetic.scm.planning.PlanningService.MaterialRow;
import com.cosmetic.scm.planning.PlanningService.PlanParams;
import com.cosmetic.scm.security.FormulaAccess;
import com.cosmetic.scm.security.PriceAccess;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** APS / MRP 计划模块接口：补货建议、MRP 展开、分时段 MRP、齐套预检、APS 有限产能排程、ATP/CTP、S&OP 预测修正与计划快照。 */
@RestController
@RequestMapping("/api/planning")
@RequiredArgsConstructor
@Validated
public class PlanningController {

    private final PlanningService planning;
    private final ApsSchedulingService aps;
    private final PlanningGovernanceService governance;
    private final ShortCache cache;
    private final AuditService audit;
    private final TimeProvider time;

    // ---------- 成品补货 & 物料 MRP & 齐套 ----------

    @GetMapping("/finished-goods")
    public List<FgRow> finishedGoods(@RequestParam(defaultValue = "90") int windowDays,
                                     @RequestParam(defaultValue = "30") int leadDays,
                                     @RequestParam(defaultValue = "15") int safetyDays,
                                     @RequestParam(defaultValue = "60") int coverDays,
                                     @RequestParam(defaultValue = "false") boolean useForecast,
                                     @RequestParam(defaultValue = "false") boolean excludeNearExpiry,
                                     @RequestParam(defaultValue = "false") boolean fresh) {
        PlanParams params = validParams(windowDays, leadDays, safetyDays, coverDays, useForecast, excludeNearExpiry);
        if (fresh) {
            cache.evict("planning:" + params);
        }
        List<FgRow> rows = cache.get("planning:" + params, () -> planning.finishedGoods(params));
        // 缓存里存完整数据，返回前按当前用户价格权限脱敏，避免非涉价岗位越权看到成本与指导价
        return PriceAccess.allowed() ? rows : rows.stream().map(FgRow::withoutPrice).toList();
    }

    /** 按当前页面参数实时导出成品补货建议（解决固定默认参数导出与页面视图不一致的问题）。 */
    @GetMapping("/export/fg")
    public ResponseEntity<byte[]> exportFinishedGoods(@RequestParam(defaultValue = "90") int windowDays,
                                                      @RequestParam(defaultValue = "30") int leadDays,
                                                      @RequestParam(defaultValue = "15") int safetyDays,
                                                      @RequestParam(defaultValue = "60") int coverDays,
                                                      @RequestParam(defaultValue = "false") boolean useForecast,
                                                      @RequestParam(defaultValue = "false") boolean excludeNearExpiry) {
        PlanParams params = validParams(windowDays, leadDays, safetyDays, coverDays, useForecast, excludeNearExpiry);
        boolean showPrice = PriceAccess.allowed();
        List<List<Object>> rows = new ArrayList<>();
        for (FgRow r : planning.finishedGoods(params)) {
            List<Object> row = new ArrayList<>();
            row.add(r.code()); row.add(r.name()); row.add(r.unit()); row.add(r.shipped()); row.add(r.dailyDemand());
            row.add(r.available()); row.add(r.nearExpiry()); row.add(r.firmDemand()); row.add(r.pendingRelease());
            row.add(r.wip()); row.add(r.projected()); row.add(r.safetyStock()); row.add(r.reorderPoint());
            row.add(r.daysOfSupply()); row.add(r.belowReorderPoint() ? "是" : "否"); row.add(r.suggested());
            row.add(r.factoryName()); row.add(showPrice ? r.unitCost() : null); row.add(showPrice ? r.listPrice() : null);
            row.add(r.leadDays()); row.add(r.factoryLeadDays()); row.add(r.materialLeadDays()); row.add(r.qcLeadDays());
            row.add(r.forecastMethod()); row.add(r.coverAfterDays());
            rows.add(row);
        }
        List<String> headers = List.of("成品编码", "成品名称", "单位", "观察期出库", "日均需求",
                "可用库存", "其中临期", "待审订货需求", "待上市放行", "在制生产", "预计可用",
                "安全库存", "再订货点", "可售天数", "低于再订货点", "建议补产", "建议生产方",
                "单位成本(元)", "指导价(元)", "综合周期(天)", "其中生产(天)", "其中备料(天)", "其中检验(天)",
                "预测方法", "补后可售天数");
        byte[] content = XlsxWriter.write("成品补货建议", headers, rows);
        audit.log("导出报表", "成品补货建议（自定义参数）", rows.size() + " 行，useForecast=" + useForecast + "，excludeNearExpiry=" + excludeNearExpiry);
        String fileName = "成品补货建议-" + time.today() + ".xlsx";
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build().toString())
                .body(content);
    }

    @PostMapping("/materials")
    public List<MaterialRow> materials(@Valid @RequestBody MaterialReq req) {
        FormulaAccess.require();
        return planning.materials(req);
    }

    @GetMapping("/materials-now")
    public List<PlanningService.MaterialNow> materialsNow(@RequestParam List<Long> itemIds) {
        FormulaAccess.require();
        return planning.materialsNow(itemIds.stream().distinct().toList());
    }

    @PostMapping("/time-phased-mrp")
    public List<PlanningService.TimePhasedMaterialRow> timePhasedMrp(@Valid @RequestBody(required = false) PlanningService.TimePhasedReq req) {
        FormulaAccess.require();
        return planning.timePhasedMrp(req);
    }

    @GetMapping("/kitting")
    public List<PlanningService.KittingOrderRow> kitting() {
        FormulaAccess.require();
        return planning.kittingCheck();
    }

    // ---------- 批量原子生单 ----------

    @PostMapping("/batch-mos")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION')")
    public PlanningGovernanceService.BatchCreatedResult batchCreateMos(@Valid @RequestBody PlanningGovernanceService.BatchMoReq req) {
        return governance.batchCreateMos(req);
    }

    @PostMapping("/batch-pos")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE')")
    public PlanningGovernanceService.BatchCreatedResult batchCreatePos(@Valid @RequestBody PlanningGovernanceService.BatchPoReq req) {
        return governance.batchCreatePos(req);
    }

    // ---------- APS 有限产能排程 & ATP/CTP ----------

    @GetMapping("/aps/board")
    public ApsSchedulingService.ApsBoard apsBoard(@RequestParam(defaultValue = "28") int days) {
        return aps.board(days);
    }

    @PutMapping("/aps/orders/{moId}/schedule")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION')")
    public ApsSchedulingService.ScheduleOrderRow updateSchedule(@PathVariable Long moId,
                                                                @Valid @RequestBody ApsSchedulingService.ScheduleReq req) {
        return aps.updateSchedule(moId, req);
    }

    @PostMapping("/aps/auto-schedule")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION')")
    public ApsSchedulingService.AutoScheduleResult autoSchedule(@Valid @RequestBody(required = false) ApsSchedulingService.AutoScheduleReq req) {
        return aps.autoSchedule(req);
    }

    @GetMapping("/aps/atp")
    public ApsSchedulingService.AtpResult atp(@RequestParam Long itemId,
                                              @RequestParam BigDecimal qty,
                                              @RequestParam(required = false) Integer minShelfPct) {
        return aps.atp(itemId, qty, minShelfPct);
    }

    // ---------- S&OP 人工预测修正 ----------

    @GetMapping("/forecast-overrides")
    public List<PlanningGovernanceService.ForecastOverrideView> listForecastOverrides() {
        return governance.listForecastOverrides();
    }

    @PostMapping("/forecast-overrides")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','SALES')")
    public PlanningGovernanceService.ForecastOverrideView saveForecastOverride(@Valid @RequestBody PlanningGovernanceService.ForecastOverrideReq req) {
        return governance.saveForecastOverride(req);
    }

    @DeleteMapping("/forecast-overrides/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','SALES')")
    public void deleteForecastOverride(@PathVariable Long id) {
        governance.deleteForecastOverride(id);
    }

    // ---------- 计划快照与达成率 ----------

    @GetMapping("/snapshots")
    public List<PlanningGovernanceService.SnapshotSummaryView> listSnapshots() {
        return governance.listSnapshots();
    }

    @PostMapping("/snapshots")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','PURCHASE')")
    public PlanningGovernanceService.SnapshotSummaryView createSnapshot(@Valid @RequestBody PlanningGovernanceService.CreateSnapshotReq req) {
        return governance.createSnapshot(req);
    }

    @GetMapping("/snapshots/{id}")
    public PlanningGovernanceService.SnapshotDetailView snapshotDetail(@PathVariable Long id) {
        return governance.snapshotDetail(id);
    }

    // ---------- 计划主参数维护 ----------

    @GetMapping("/params")
    public PlanningGovernanceService.PlanningParamsOverview listPlanningParams() {
        return governance.listPlanningParams();
    }

    @PutMapping("/params/items/{itemId}")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','PURCHASE')")
    public PlanningGovernanceService.ItemParamView updateItemPlanParams(@PathVariable Long itemId,
                                                                        @Valid @RequestBody PlanningGovernanceService.ItemPlanParamReq req) {
        return governance.updateItemPlanParams(itemId, req);
    }

    @PutMapping("/params/boms/{fgItemId}/scrap")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','QA','QSO')")
    public void updateBomScrap(@PathVariable Long fgItemId, @Valid @RequestBody PlanningGovernanceService.BomScrapReq req) {
        FormulaAccess.require();
        governance.updateBomScrap(fgItemId, req);
    }

    @PutMapping("/params/work-areas/{workAreaId}/capacity")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION')")
    public PlanningGovernanceService.WorkAreaCapView updateWorkAreaCapacity(@PathVariable Long workAreaId,
                                                                            @Valid @RequestBody PlanningGovernanceService.WorkAreaCapReq req) {
        return governance.updateWorkAreaCapacity(workAreaId, req);
    }

    @PutMapping("/params/partners/{partnerId}/capacity")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','PURCHASE')")
    public PlanningGovernanceService.PartnerCapView updatePartnerCapacity(@PathVariable Long partnerId,
                                                                        @Valid @RequestBody PlanningGovernanceService.PartnerCapReq req) {
        return governance.updatePartnerCapacity(partnerId, req);
    }

    private static PlanParams validParams(int windowDays, int leadDays, int safetyDays, int coverDays,
                                          boolean useForecast, boolean excludeNearExpiry) {
        if (windowDays < 7 || windowDays > 365 || leadDays < 0 || leadDays > 180 || safetyDays < 0 || safetyDays > 180
                || coverDays < 0 || coverDays > 365) {
            throw new BizException("参数超出范围：观察 7–365 天，交付周期和安全天数 0–180 天，覆盖 0–365 天");
        }
        return new PlanParams(windowDays, leadDays, safetyDays, coverDays, useForecast, excludeNearExpiry);
    }
}
