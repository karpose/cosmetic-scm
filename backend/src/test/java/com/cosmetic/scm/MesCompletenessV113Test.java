package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.cosmetic.scm.attachment.AttachmentService;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.CalibrationResult;
import com.cosmetic.scm.domain.ClearancePhase;
import com.cosmetic.scm.domain.Decision;
import com.cosmetic.scm.domain.EquipmentStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.mes.EquipmentService;
import com.cosmetic.scm.mes.MesService;
import com.cosmetic.scm.mes.RoutingService;
import com.cosmetic.scm.mes.WorkAreaService;
import com.cosmetic.scm.production.MfgIssue;
import com.cosmetic.scm.production.MfgIssueRepository;
import com.cosmetic.scm.production.OrderApprovalService;
import com.cosmetic.scm.production.OrderExceptionService;
import com.cosmetic.scm.production.ProductionService;
import com.cosmetic.scm.production.ReworkService;
import com.cosmetic.scm.qms.DeviationService;
import com.cosmetic.scm.quality.QualityService;
import com.cosmetic.scm.report.ReportService;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.UserRepository;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/** V113 MES 生产执行完整性端到端集成测试（覆盖 P0/P1/P2 全部新增能力）。 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-mes-v113;MODE=MySQL;DB_CLOSE_DELAY=-1")
@WithMockUser(username = "prod1", roles = "PRODUCTION")
class MesCompletenessV113Test {

    @Autowired OwnSteps own;
    @Autowired MesService mes;
    @Autowired RoutingService routings;
    @Autowired WorkAreaService workAreas;
    @Autowired EquipmentService equipment;
    @Autowired ProductionService production;
    @Autowired OrderExceptionService exceptions;
    @Autowired ReworkService rework;
    @Autowired QualityService quality;
    @Autowired DeviationService deviations;
    @Autowired DashboardService dashboard;
    @Autowired ReportService reports;
    @Autowired AttachmentService attachments;
    @Autowired BatchRepository batches;
    @Autowired MfgIssueRepository issues;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired TimeProvider time;

    private Long id(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }

    private Long factory() {
        return id("select id from partner where code = 'OWN-01'");
    }

    private Long cream() {
        return id("select id from item where code = 'FG-CRM-002'");
    }

    private Long warehouse() {
        return id("select id from warehouse where code = 'WH-MAIN'");
    }

    private AppUser user(String name) {
        return users.findByUsername(name).orElseThrow();
    }

    private Long issuedOrder() {
        Long mo = production.create(new ProductionService.CreateMoReq(factory(), cream(), new BigDecimal("100"), time.today())).id();
        production.issue(mo);
        return mo;
    }

    // ---------- P0-1 & P0-4: 开工前清场作废、物料异常拦截、称量复核 ----------

    @Test
    void p0BeforeClearanceVoidAndFrozenMaterialBlockAndWeighingCheck() {
        Long area1 = workAreas.create(new WorkAreaService.AreaReq("V113清场A区", "测试")).id();
        Long area2 = workAreas.create(new WorkAreaService.AreaReq("V113清场B区", "测试")).id();
        Long mo = issuedOrder();

        // P0-4: 发料批次冻结时，禁止开工前清场
        MfgIssue issue = issues.findByMoIdOrderByIdAsc(mo).get(0);
        jdbc.update("update batch set status = 'FROZEN' where id = ?", issue.getBatchId());
        try {
            assertThatThrownBy(() -> mes.clearance(mo, new MesService.ClearanceReq(
                    ClearancePhase.BEFORE, area1, null, true, true, true, "备注", "-"), user("prod1")))
                    .hasMessageContaining("质量异常，不能开工清场");
        } finally {
            jdbc.update("update batch set status = 'RELEASED' where id = ?", issue.getBatchId());
        }

        // 正常开工前清场并持久化三项核对与备注
        var rec = mes.clearance(mo, new MesService.ClearanceReq(
                ClearancePhase.BEFORE, area1, "上批产品", true, true, true, "清场检查无误", "-"), user("prod1"));
        assertThat(rec.clearances()).singleElement().satisfies(c -> {
            assertThat(c.materialsCleared()).isTrue();
            assertThat(c.equipmentCleaned()).isTrue();
            assertThat(c.documentsCleared()).isTrue();
            assertThat(c.note()).isEqualTo("清场检查无误");
        });

        // P0-1: 尚未执行工序前，允许作废开工前清场并释放区域
        var voided = mes.voidBeforeClearance(mo, new MesService.VoidReq("选错生产区域", "-"), user("qa1"));
        assertThat(voided.clearances()).isEmpty();
        assertThat(voided.voided()).singleElement().satisfies(c -> {
            assertThat(c.voidReason()).isEqualTo("选错生产区域");
            assertThat(c.voidedByName()).isNotBlank();
        });
        assertThat(mes.started(mo)).isFalse();

        // 重新在 area2 清场
        mes.clearance(mo, new MesService.ClearanceReq(
                ClearancePhase.BEFORE, area2, null, true, true, true, null, "-"), user("prod1"));

        // P0-4: 车间称量双人复核（称量人不能自复核）
        var wRec = mes.addWeighing(mo, new MesService.WeighingReq(
                issue.getBatchId(), issue.getQty(), issue.getQty(), "电子秤称量复核"));
        assertThat(wRec.weighings()).hasSize(1);
        Long checkId = wRec.weighings().get(0).id();
        assertThatThrownBy(() -> mes.verifyWeighing(mo, checkId, user("prod1")))
                .hasMessageContaining("称量复核人不能是称量人");
        var verified = mes.verifyWeighing(mo, checkId, user("qa1"));
        assertThat(verified.weighings().get(0).verifiedBy()).isEqualTo("qa1");
        assertThat(verified.weighings().get(0).verifiedAt()).isNotNull();

        // 执行第 1 道工序后，不能再作废开工前清场
        mes.startStep(mo, 1);
        var afterStep1 = mes.recordStep(mo, 1, new MesService.StepReq(null, "称量完毕"));
        assertThat(afterStep1.steps().get(0).startedAt()).isNotNull();
        assertThat(afterStep1.steps().get(0).operatorName()).isNotBlank();
        assertThatThrownBy(() -> mes.voidBeforeClearance(mo, new MesService.VoidReq("太晚了", "-"), user("qa1")))
                .hasMessageContaining("已有工序执行");

        // 报废该单并验证报废未清场待办
        exceptions.scrapOrder(mo, new OrderExceptionService.ScrapOrderReq("测试终止", "-"), user("qa1"));
        assertThat(dashboard.summary().todos()).extracting(DashboardService.Todo::kind).contains("SCRAP_CLEARANCE");
        mes.clearance(mo, new MesService.ClearanceReq(
                ClearancePhase.AFTER, area2, null, true, true, true, "报废清场", "-"), user("qa1"));
    }

    // ---------- P0-2: 批记录受控更正 + 工序级附件 ----------

    @Test
    void p0StepCorrectionAndStepAttachment() {
        Long area = workAreas.create(new WorkAreaService.AreaReq("V113更正区", null)).id();
        Long mo = issuedOrder();
        own.clear(mo, ClearancePhase.BEFORE, area);
        var r1 = mes.recordStep(mo, 1, new MesService.StepReq(null, "初始备注"));
        Long step1Id = r1.steps().get(0).id();

        // 工序级附件上传
        MockMultipartFile file = new MockMultipartFile("file", "step1.txt", "text/plain", "IPC record".getBytes());
        attachments.upload(OwnerType.BATCH_RECORD_STEP, step1Id, file, "称量小票");
        assertThat(mes.record(mo).steps().get(0).attachmentCount()).isEqualTo(1L);

        // 关键工序待复核待办
        assertThat(dashboard.summary().todos()).extracting(DashboardService.Todo::kind).contains("STEP_REVIEW");
        mes.review(mo, 1, user("qa1"));

        // 执行第 2 道工序（乳化温度 70-80）
        Long eqEm = id("select id from equipment where code = 'EQ-EM-01'");
        mes.recordStep(mo, 2, new MesService.StepReq(new BigDecimal("75"), "正常", eqEm));

        // 申请更正第 2 道工序 IPC 数值为超限值 85（笔误修正）
        var corrRec = mes.requestCorrection(mo, 2, new MesService.CorrectionReq(
                "IPC_VALUE", new BigDecimal("85"), null, null, null, "记录表核对实测为85℃"));
        assertThat(corrRec.corrections()).hasSize(1);
        assertThat(corrRec.missing()).anyMatch(m -> m.contains("批记录更正申请待质量部门签批"));
        assertThat(dashboard.summary().todos()).extracting(DashboardService.Todo::kind).contains("STEP_CORRECTION");
        Long corrId = corrRec.corrections().get(0).id();

        // 申请人不能自己签批
        assertThatThrownBy(() -> mes.decideCorrection(mo, corrId, new MesService.CorrectionDecideReq(true, "同意", "-"), user("prod1")))
                .hasMessageContaining("申请人以外");

        // QA 签批通过：自动更新数值并生成超限偏差
        var approved = mes.decideCorrection(mo, corrId, new MesService.CorrectionDecideReq(true, "核对原始仪表单属实", "-"), user("qa1"));
        assertThat(approved.corrections().get(0).status()).isEqualTo("APPROVED");
        assertThat(approved.steps().get(1).ipcValue()).isEqualByComparingTo("85");
        assertThat(approved.steps().get(1).ipcPass()).isFalse();
        assertThat(approved.steps().get(1).deviationNo()).isNotBlank();

        exceptions.scrapOrder(mo, new OrderExceptionService.ScrapOrderReq("清理", "-"), user("qa1"));
        own.clear(mo, ClearancePhase.AFTER, area);
    }

    // ---------- P0-3: 自产不合格成品返工 ----------

    @Test
    void p0OwnRejectedFinishedGoodsRework() {
        Long area = workAreas.create(new WorkAreaService.AreaReq("V113返工区", null)).id();
        Long mo = issuedOrder();
        own.clear(mo, ClearancePhase.BEFORE, area);
        Long eqEm = id("select id from equipment where code = 'EQ-EM-01'");
        Long eqFl = id("select id from equipment where code = 'EQ-FL-01'");
        mes.recordStep(mo, 1, new MesService.StepReq(null, null));
        mes.review(mo, 1, user("qa1"));
        mes.recordStep(mo, 2, new MesService.StepReq(new BigDecimal("75"), null, eqEm));
        mes.recordStep(mo, 3, new MesService.StepReq(new BigDecimal("6"), null));
        mes.recordStep(mo, 4, new MesService.StepReq(new BigDecimal("50"), null, eqFl));
        mes.review(mo, 4, user("qa1"));
        mes.recordStep(mo, 5, new MesService.StepReq(null, null));
        own.clear(mo, ClearancePhase.AFTER, area);
        production.complete(mo, new ProductionService.CompleteReq(
                new BigDecimal("100"), null, null, warehouse(), false, null, List.of(), null, null, null, null));
        Long outBatchId = id("select out_batch_id from mfg_order where id = " + mo);

        // 质量判定为不合格
        quality.marketRelease(outBatchId, new QualityService.ReleaseReq(
                Decision.REJECTED, "QC-REJ-1", "装量轻微偏低需返工", false, true, true, true, 0, null, "Demo@12345",
                null, null, null, null, null), user("qso1"));
        assertThat(batches.findById(outBatchId).orElseThrow().getStatus()).isEqualTo(BatchStatus.REJECTED);

        // 可基于自产不合格成品下 OWN 返工单
        var basis = rework.basis(outBatchId);
        assertThat(basis.problem()).isNull();
        assertThat(basis.available()).isEqualByComparingTo("100");
        var rw = rework.create(new ReworkService.CreateReq(
                outBatchId, new BigDecimal("50"), time.today(), "灌装参数漂移", "料体合格可重新灌装", "重新灌装并全检", "RW-OWN-001"));
        assertThat(rw.moType()).isEqualTo(MoType.OWN);
        assertThat(rw.processingUnitFee()).isNull();
        // 下单人不能自批，切换到 qa1 批准
        assertThatThrownBy(() -> rework.decide(rw.id(), new OrderApprovalService.DecideReq(true, "自批", "Demo@12345")))
                .hasMessageContaining("批准人不能是下单人");
        var prevAuth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        try {
            org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                    new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                            "qa1", "Demo@12345", List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_QA"))));
            var approvedRw = rework.decide(rw.id(), new OrderApprovalService.DecideReq(true, "同意自产返工", "Demo@12345"));
            assertThat(approvedRw.moType()).isEqualTo(MoType.OWN);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(prevAuth);
        }
        production.cancel(rw.id(), new ProductionService.CancelReq("测试清理"));
    }

    // ---------- P1-1, P1-2, P1-3, P1-4: 设备编辑/维保不合格/多设备/多IPC定性/环境关联/工作台/报表 ----------

    @Test
    void p1EquipmentMultiIpcEnvSnapshotWorkbenchAndReports() {
        // P1-1: 设备编辑 + 维保不合格自动停用并生成重大偏差 + 维保到期提醒
        Long eqA = equipment.create(new EquipmentService.EquipmentReq("EQ-V113-A", "均质锅A", "一楼", true, 12)).id();
        Long eqB = equipment.create(new EquipmentService.EquipmentReq("EQ-V113-B", "均质锅B", "一楼", false, null)).id();
        var updated = equipment.update(eqA, new EquipmentService.UpdateReq("均质锅A-改", "二楼洁净间", true, 6));
        assertThat(updated.name()).isEqualTo("均质锅A-改");
        assertThat(updated.location()).isEqualTo("二楼洁净间");
        assertThat(updated.cycleMonths()).isEqualTo(6);
        equipment.calibrate(eqA, new EquipmentService.CalibrationReq(time.today(), CalibrationResult.PASS, "CERT-113", null, null));

        // 登记一条快到期的合格维保 -> 进入 Dashboard 待办
        equipment.addMaintenance(eqB, new EquipmentService.MaintenanceReq(
                "PM", time.today().minusDays(20), time.today().plusDays(3), "例行保养", "PASS", "维修工张", "主管李"));
        assertThat(dashboard.summary().todos()).extracting(DashboardService.Todo::kind).contains("EQUIPMENT_MAINT");

        // 登记维保 FAIL -> 自动停用 + 生成重大偏差
        Long eqFail = equipment.create(new EquipmentService.EquipmentReq("EQ-V113-F", "故障罐", "一楼", false, null)).id();
        equipment.addMaintenance(eqFail, new EquipmentService.MaintenanceReq(
                "CLEAN", time.today(), null, "微生物擦拭超标", "FAIL", "清洁员王", null));
        var failView = equipment.list().stream().filter(e -> e.id().equals(eqFail)).findFirst().orElseThrow();
        assertThat(failView.status()).isEqualTo(EquipmentStatus.STOPPED);
        assertThat(failView.usable()).isFalse();
        assertThat(deviations.open()).anyMatch(d -> d.title().contains("EQ-V113-F") && d.title().contains("清洁消毒不合格"));

        // P1-2: 多参数 + 定性 IPC 工艺路线与执行 + 多设备关联
        Long serumId = id("select id from item where code = 'FG-SER-001'");
        var vList = routings.submit(serumId, new RoutingService.SubmitReq(List.of(
                new RoutingService.StepReq("乳化配制", "高速均质", false, null, null, null, null, true, true, List.of(
                        new RoutingService.IpcReq("温度", "NUMERIC", new BigDecimal("70"), new BigDecimal("80"), "℃", null),
                        new RoutingService.IpcReq("外观与气味", "QUALITATIVE", null, null, null, "均匀无颗粒、无异味")
                ))
        ), "V113多参数与定性IPC"));
        routings.decide(serumId, vList.get(0).id(), new RoutingService.DecideReq(true, "批准", "-"), user("qso1"));

        // P1-3: 生产区域关联环境监测区（storage_area）
        Long saId = id("select min(id) from storage_area");
        Long envWorkArea = workAreas.create(new WorkAreaService.AreaReq("V113洁净乳化间", "绑定环境区", saId)).id();
        assertThat(workAreas.list()).anyMatch(a -> a.id().equals(envWorkArea) && saId.equals(a.storageAreaId()));

        Long moSerum = production.create(new ProductionService.CreateMoReq(factory(), serumId, BigDecimal.TEN, time.today())).id();
        production.issue(moSerum);
        own.clear(moSerum, ClearancePhase.BEFORE, envWorkArea);

        var recBefore = mes.record(moSerum);
        assertThat(recBefore.envSnapshot()).isNotNull();
        assertThat(recBefore.envSnapshot().storageAreaId()).isEqualTo(saId);
        assertThat(recBefore.steps().get(0).ipcs()).hasSize(2);

        // 执行工序：绑定两台设备（eqA + eqB），定量合格 + 定性不合格（自动生成偏差）
        Long ipc1Id = recBefore.steps().get(0).ipcs().get(0).id();
        Long ipc2Id = recBefore.steps().get(0).ipcs().get(1).id();
        var recDone = mes.recordStep(moSerum, 1, new MesService.StepReq(
                null, "外观有轻微气泡需排查", null, List.of(eqA, eqB),
                List.of(
                        new MesService.IpcValueReq(ipc1Id, 1, new BigDecimal("75"), null, null),
                        new MesService.IpcValueReq(ipc2Id, 2, null, "表面可见微小气泡", false)
                ),
                time.now().minusMinutes(30)));
        var s0 = recDone.steps().get(0);
        assertThat(s0.equipmentNames()).hasSize(2);
        assertThat(s0.ipcPass()).isFalse();
        assertThat(s0.ipcs().get(0).ipcPass()).isTrue();
        assertThat(s0.ipcs().get(1).ipcPass()).isFalse();
        assertThat(s0.ipcs().get(1).deviationNo()).isNotBlank();

        // 多设备校准不合格追溯能覆盖子表
        var calFail = equipment.calibrate(eqA, new EquipmentService.CalibrationReq(time.today(), CalibrationResult.FAIL, null, null, "探头偏移"));
        assertThat(equipment.affectedOrders(eqA, calFail.calibrations().get(0).id()))
                .anyMatch(o -> o.moId().equals(moSerum));

        // P2: 车间执行工作台
        var wb = mes.workbench();
        assertThat(wb.activeOrders()).anyMatch(o -> o.moId().equals(moSerum) && "V113洁净乳化间".equals(o.areaName()));

        // P1-4: 四个 MES 报表导出接口
        assertThat(reports.export("batch-records", time.today().minusMonths(1), time.today()).content()).isNotEmpty();
        assertThat(reports.export("ipc-exceptions", null, null).content()).isNotEmpty();
        assertThat(reports.export("equipment-maintenance", time.today().minusMonths(1), time.today()).content()).isNotEmpty();
        assertThat(reports.export("routings", null, null).content()).isNotEmpty();

        exceptions.scrapOrder(moSerum, new OrderExceptionService.ScrapOrderReq("测试清理", "-"), user("qa1"));
        own.clear(moSerum, ClearancePhase.AFTER, envWorkArea);
    }
}
