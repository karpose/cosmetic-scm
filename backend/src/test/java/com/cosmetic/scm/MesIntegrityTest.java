package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.CalibrationResult;
import com.cosmetic.scm.domain.ClearancePhase;
import com.cosmetic.scm.domain.Decision;
import com.cosmetic.scm.domain.DeviationArea;
import com.cosmetic.scm.domain.DeviationLevel;
import com.cosmetic.scm.domain.EquipmentStatus;
import com.cosmetic.scm.domain.MaterialReturnStatus;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.RoutingStatus;
import com.cosmetic.scm.golive.GoLiveService;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.InventoryService;
import com.cosmetic.scm.mes.EquipmentService;
import com.cosmetic.scm.mes.MesService;
import com.cosmetic.scm.mes.RoutingService;
import com.cosmetic.scm.production.MaterialReturnService;
import com.cosmetic.scm.production.MfgIssue;
import com.cosmetic.scm.production.MfgIssueRepository;
import com.cosmetic.scm.production.OrderExceptionService;
import com.cosmetic.scm.production.OrderReadiness;
import com.cosmetic.scm.production.OwnProductionService;
import com.cosmetic.scm.production.ProductionService;
import com.cosmetic.scm.qms.DeviationService;
import com.cosmetic.scm.quality.QualityService;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.UserRepository;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** 自有生产开关和批生产记录的完整性。用单独的库，每个用例自己下单、用自己的生产区域；不套测试事务，加锁顺序照实检查。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-mes-integrity;MODE=MySQL;DB_CLOSE_DELAY=-1")
@WithMockUser(username = "prod1", roles = "PRODUCTION")
class MesIntegrityTest {

    private static final BigDecimal QTY = new BigDecimal("100");

    @Autowired OwnSteps own;
    @Autowired OwnProductionService settings;
    @Autowired RoutingService routings;
    @Autowired MesService mes;
    @Autowired EquipmentService equipment;
    @Autowired ProductionService production;
    @Autowired OrderExceptionService exceptions;
    @Autowired MaterialReturnService returns;
    @Autowired OrderReadiness readiness;
    @Autowired DeviationService deviations;
    @Autowired QualityService quality;
    @Autowired InventoryService inventory;
    @Autowired GoLiveService goLive;
    @Autowired DashboardService dashboard;
    @Autowired BatchRepository batches;
    @Autowired MfgIssueRepository issues;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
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

    private Long serum() {
        return id("select id from item where code = 'FG-SER-001'");
    }

    private Long warehouse() {
        return id("select id from warehouse where code = 'WH-MAIN'");
    }

    private AppUser user(String name) {
        return users.findByUsername(name).orElseThrow();
    }

    private Long planned() {
        return production.create(new ProductionService.CreateMoReq(factory(), cream(), QTY, time.today())).id();
    }

    private Long issued() {
        Long mo = planned();
        production.issue(mo);
        return mo;
    }

    /** 示例面霜的五道工序，从 from 做到 to。 */
    private void steps(Long mo, int from, int to) {
        for (int no = from; no <= to; no++) {
            Long eq = no == 2 ? id("select id from equipment where code = 'EQ-EM-01'") : no == 4 ? id("select id from equipment where code = 'EQ-FL-01'") : null;
            BigDecimal value = switch (no) {
                case 2 -> new BigDecimal("75");
                case 3 -> new BigDecimal("6");
                case 4 -> new BigDecimal("50");
                default -> null;
            };
            mes.recordStep(mo, no, new MesService.StepReq(value, null, eq));
            if (no == 1 || no == 4) {
                mes.review(mo, no, user("qa1"));
            }
        }
    }

    private void record(Long mo, Long area) {
        own.clear(mo, ClearancePhase.BEFORE, area);
        steps(mo, 1, 5);
        own.clear(mo, ClearancePhase.AFTER, area);
    }

    private ProductionService.CompleteReq complete(String qty, LocalDate mfg, String balanceNote, String dateNote) {
        return new ProductionService.CompleteReq(new BigDecimal(qty), mfg, null, warehouse(), false, balanceNote, List.of(), null, null, null, dateNote);
    }

    private QualityService.ReleaseReq release(String recordNote) {
        return new QualityService.ReleaseReq(Decision.RELEASED, "QC-1", "符合要求", false, true, true, true, 2, "A-1", "Demo@12345", null, null, null, null, recordNote);
    }

    private Batch out(Long mo) {
        return batches.findById(id("select out_batch_id from mfg_order where id = " + mo)).orElseThrow();
    }

    private String audit(String action) {
        return String.join("\n", jdbc.queryForList("select concat(target, ' ', coalesce(detail, ''), ' ', coalesce(reason, '')) from audit_log where action = ? order by id desc", String.class, action));
    }

    private boolean check(String key, OrderReadiness.Gate gate, OrderReadiness.View v) {
        return v.checks().stream().anyMatch(c -> c.key().equals(key) && !c.ok() && c.gate() == gate);
    }

    // ---------- 开关 ----------

    @Test
    void switchBlocksOwnOrdersAndRoutingsButKeepsHistory() throws Exception {
        assertThat(settings.view().enabled()).isTrue();
        // 示例里有一张没完工的自产工单
        var off = new OwnProductionService.ChangeReq(false, "只做委托生产", "-");
        assertThatThrownBy(() -> settings.change(off, user("admin"))).hasMessageContaining("没有完工");
        List<Long> open = jdbc.queryForList("select id from mfg_order where mo_type = 'OWN' and status in ('PLANNED', 'ISSUED')", Long.class);
        List<String> before = jdbc.queryForList("select status from mfg_order where mo_type = 'OWN' and status in ('PLANNED', 'ISSUED') order by id", String.class);
        jdbc.update("update mfg_order set status = 'COMPLETED' where mo_type = 'OWN' and status in ('PLANNED', 'ISSUED')");
        try {
            assertThat(settings.change(off, user("admin")).enabled()).isFalse();
            assertThatThrownBy(() -> settings.change(off, user("admin"))).hasMessageContaining("已经是关闭的");
            assertThatThrownBy(this::planned).hasMessageContaining("没有打开自有生产");
            assertThatThrownBy(() -> own.route(serum())).hasMessageContaining("没有打开自有生产");
            assertThat(check("OWN_PRODUCTION", OrderReadiness.Gate.ORDER, readiness.preview(factory(), cream(), com.cosmetic.scm.domain.MoStage.WHOLE))).isTrue();
            assertThat(goLive.checklist().toString()).contains("没有打开，只做委托生产").doesNotContain("没有签批过的工艺路线");
            // 以前的工艺路线照样能查
            assertThat(routings.versions(cream())).isNotEmpty();
            assertThat(audit("关闭自有生产")).contains("只做委托生产");
        } finally {
            if (!settings.view().enabled()) {
                settings.change(new OwnProductionService.ChangeReq(true, "恢复", "-"), user("admin"));
            }
            java.util.Collections.sort(open);
            for (int i = 0; i < open.size(); i++) {
                jdbc.update("update mfg_order set status = ? where id = ?", before.get(i), open.get(i));
            }
        }
        // 只有管理员能改，密码要对
        mvc.perform(get("/api/own-production")).andExpect(status().isOk());
        mvc.perform(put("/api/own-production").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false,\"reason\":\"x\",\"password\":\"Demo@12345\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "admin", roles = "ADMIN")
    void switchNeedsTheRightPassword() throws Exception {
        String r = mvc.perform(put("/api/own-production").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false,\"reason\":\"x\",\"password\":\"wrong\"}"))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(r).contains("签批密码不正确");
    }

    // ---------- 工艺路线 ----------

    @Test
    void orderWithoutSignedRoutingCannotBeIssued() {
        Long mo = production.create(new ProductionService.CreateMoReq(factory(), serum(), BigDecimal.TEN, time.today())).id();
        try {
            assertThat(check("ROUTING", OrderReadiness.Gate.ISSUE, readiness.forOrder(mo))).isTrue();
            assertThatThrownBy(() -> production.issue(mo)).hasMessageContaining("没有生效的工艺路线").hasMessageContaining("不能发料");
            assertThat(issues.findByMoId(mo)).isEmpty();
            // 提交了还没签批的也不算
            Long v = routings.submit(serum(), new RoutingService.SubmitReq(List.of(new RoutingService.StepReq("配制", null, false, null, null, null, null)), "首版")).get(0).id();
            assertThatThrownBy(() -> production.issue(mo)).hasMessageContaining("没有生效的工艺路线");
            assertThat(dashboard.summary().todos()).extracting(DashboardService.Todo::kind).contains("ROUTING_APPROVE");
            routings.withdraw(serum(), v);
        } finally {
            production.cancel(mo, new ProductionService.CancelReq("测试"));
        }
    }

    @Test
    void routingChangesNeedAnotherPersonAndKeepEveryVersion() {
        Long mo = issued();
        List<RoutingService.StepReq> now = routings.current(cream()).stream().map(s -> new RoutingService.StepReq(s.name(), s.instruction(), s.critical(), s.ipcName(),
                s.ipcMin(), "乳化".equals(s.name()) ? new BigDecimal("90") : s.ipcMax(), s.ipcUnit(), s.requiresEquipment(), s.bulkStep())).toList();
        assertThatThrownBy(() -> own.route(cream(), routings.current(cream()).stream().map(s -> new RoutingService.StepReq(s.name(), s.instruction(), s.critical(),
                s.ipcName(), s.ipcMin(), s.ipcMax(), s.ipcUnit(), s.requiresEquipment(), s.bulkStep())).toList())).hasMessageContaining("一样");
        var submitted = routings.submit(cream(), new RoutingService.SubmitReq(now, "温度上限放宽")).get(0);
        assertThat(submitted.changes()).containsExactly("“乳化”过程检验 乳化温度 70–80 ℃ → 乳化温度 70–90 ℃");
        // 签批前还是原来的限度
        assertThat(routings.current(cream()).get(1).ipcMax()).isEqualByComparingTo("80");
        assertThatThrownBy(() -> routings.submit(cream(), new RoutingService.SubmitReq(now, "再来"))).hasMessageContaining("等签批");
        var ok = new RoutingService.DecideReq(true, null, "-");
        assertThatThrownBy(() -> routings.decide(cream(), submitted.id(), ok, user("prod1"))).hasMessageContaining("提交人以外");
        assertThatThrownBy(() -> routings.decide(cream(), submitted.id(), new RoutingService.DecideReq(false, " ", "-"), user("qso1"))).hasMessageContaining("退回原因");
        var after = routings.decide(cream(), submitted.id(), ok, user("qso1"));
        assertThat(after.get(0).status()).isEqualTo(RoutingStatus.EFFECTIVE);
        assertThat(after.get(1).status()).isEqualTo(RoutingStatus.SUPERSEDED);
        assertThat(audit("签批工艺路线")).contains("乳化温度 70–80 ℃ → 乳化温度 70–90 ℃");
        // 已发料的单子仍按原来的版本
        assertThat(mes.record(mo).steps().get(1).ipcMax()).isEqualByComparingTo("80");
        assertThat(mes.record(mo).routingVersionNo()).isEqualTo(after.get(1).versionNo());
        production.cancel(mo, new ProductionService.CancelReq("测试"));
        // 改回来，不影响别的用例
        own.route(cream(), after.get(1).steps().stream().map(s -> new RoutingService.StepReq(s.name(), s.instruction(), s.critical(), s.ipcName(), s.ipcMin(), s.ipcMax(),
                s.ipcUnit(), s.requiresEquipment(), s.bulkStep())).toList());
    }

    /** 升级前发料、当时没有工艺路线的单子：放行要写明纸质记录。 */
    @Test
    void ownBatchWithoutRecordNeedsAPaperRecordNote() {
        Long mo = issued();
        jdbc.update("delete from batch_record_step where mo_id = ?", mo);
        production.complete(mo, complete("100", null, null, null));
        Batch b = out(mo);
        assertThat(quality.batchRecord(b.getId())).get().matches(r -> !r.hasRecord());
        assertThatThrownBy(() -> quality.marketRelease(b.getId(), release(null), user("qso1"))).hasMessageContaining("没有批生产记录");
        quality.marketRelease(b.getId(), release("纸质记录在品质部 3 号柜，李四审核"), user("qso1"));
        assertThat(batches.findById(b.getId()).orElseThrow().getStatus()).isEqualTo(BatchStatus.RELEASED);
        assertThat(audit("成品上市放行")).contains("纸质记录：纸质记录在品质部 3 号柜");
        assertThat(jdbc.queryForObject("select checklist from quality_decision where batch_id = ?", String.class, b.getId())).contains("（纸质记录）");
    }

    // ---------- 停产、日期、产量 ----------

    @Test
    void recallStopHoldsIssuedOwnOrders() {
        Long area = own.area("停产测试间");
        Long mo = issued();
        own.clear(mo, ClearancePhase.BEFORE, area);
        steps(mo, 1, 1);
        Long waiting = issued();
        Long batch = id("select min(id) from batch where item_id = " + serum());
        jdbc.update("insert into recall (recall_no, batch_id, item_id, reason, status, shipped_qty, stop_production, quality_issue, opened_by_name, opened_at) values ('RC-T1', ?, ?, '测试', 'OPEN', 1, true, true, 'qso1', ?)",
                batch, cream(), time.now());
        try {
            assertThatThrownBy(() -> steps(mo, 2, 2)).hasMessageContaining("已停止生产").hasMessageContaining("继续生产");
            assertThatThrownBy(() -> own.clear(waiting, ClearancePhase.BEFORE, own.area("停产测试间 2"))).hasMessageContaining("已停止生产");
        } finally {
            jdbc.update("delete from recall where recall_no = 'RC-T1'");
        }
        steps(mo, 2, 5);
        own.clear(mo, ClearancePhase.AFTER, area);
        jdbc.update("insert into recall (recall_no, batch_id, item_id, reason, status, shipped_qty, stop_production, quality_issue, opened_by_name, opened_at) values ('RC-T2', ?, ?, '测试', 'OPEN', 1, true, true, 'qso1', ?)",
                batch, cream(), time.now());
        try {
            assertThatThrownBy(() -> production.complete(mo, complete("100", null, null, null))).hasMessageContaining("已停止生产");
        } finally {
            jdbc.update("delete from recall where recall_no = 'RC-T2'");
        }
        production.complete(mo, complete("100", null, null, null));
        production.cancel(waiting, new ProductionService.CancelReq("测试"));
    }

    @Test
    void productionDateFollowsTheBatchRecord() {
        Long mo = issued();
        record(mo, own.area("日期测试间"));
        // 第一道工序做在 60 天前：以前没填生产日期就按入库当天算，有效期多出 60 天
        LocalDate first = time.today().minusDays(60);
        jdbc.update("update mfg_order set issued_at = ? where id = ?", first.atStartOfDay(), mo);
        jdbc.update("update batch_record_step set done_at = ? where mo_id = ? and step_no = 1", first.atTime(9, 0), mo);
        assertThat(mes.record(mo).firstStepOn()).isEqualTo(first);
        assertThatThrownBy(() -> production.complete(mo, complete("100", first.minusDays(1), null, null))).hasMessageContaining("和批生产记录对不上");
        production.complete(mo, complete("100", null, null, null));
        assertThat(out(mo).getMfgDate()).isEqualTo(first);
        assertThat(out(mo).getExpDate()).isBefore(time.today().plusMonths(36).minusDays(50));
    }

    @Test
    void shortYieldRaisesADeviationThatBlocksRelease() {
        Long mo = issued();
        record(mo, own.area("产量测试间"));
        assertThatThrownBy(() -> production.complete(mo, complete("12.5", null, null, null))).hasMessageContaining("物料平衡说明");
        var done = production.complete(mo, complete("12.5", null, "灌装机故障，报废 87.5", null));
        assertThat(done.balanceNote()).contains("灌装机故障");
        var dv = deviations.open().stream().filter(d -> done.moNo().equals(d.moNo())).findFirst().orElseThrow();
        assertThat(dv.level()).isEqualTo(DeviationLevel.MAJOR);
        assertThat(dv.batchNo()).isEqualTo(done.outBatchNo());
        assertThat(dv.description()).contains("12.5%").contains("灌装机故障");
        assertThatThrownBy(() -> quality.marketRelease(out(mo).getId(), release(null), user("qso1"))).hasMessageContaining(dv.deviationNo());
    }

    // ---------- 偏差 ----------

    @Test
    void manualDeviationOnAnOrderBlocksItsBatch() {
        Long mo = issued();
        String no = production.detail(mo).mo().moNo();
        assertThatThrownBy(() -> deviations.create(deviation("MO-NOPE"))).hasMessageContaining("找不到生产单");
        Long plan = planned();
        assertThatThrownBy(() -> deviations.create(deviation(production.detail(plan).mo().moNo()))).hasMessageContaining("还没有生产");
        production.cancel(plan, new ProductionService.CancelReq("测试"));
        var dv = deviations.create(deviation(no));
        assertThat(dv.moNo()).isEqualTo(no);
        assertThat(dv.batchNo()).isNull();
        record(mo, own.area("偏差测试间"));
        production.complete(mo, complete("100", null, null, null));
        assertThat(deviations.getDeviation(dv.id()).batchNo()).isEqualTo(out(mo).getBatchNo());
        assertThatThrownBy(() -> quality.marketRelease(out(mo).getId(), release(null), user("qso1"))).hasMessageContaining(dv.deviationNo());
        // 完工以后再登记到单子上的，直接挂到成品批次
        assertThat(deviations.create(deviation(no)).batchNo()).isEqualTo(out(mo).getBatchNo());
    }

    private DeviationService.DeviationReq deviation(String moNo) {
        return new DeviationService.DeviationReq(time.today(), DeviationArea.PRODUCTION, DeviationLevel.MAJOR, null, "掉落异物", "灌装时发现异物", null, time.today().plusDays(10), moNo);
    }

    // ---------- 设备 ----------

    private Long newEquipment(String code) {
        return equipment.create(new EquipmentService.EquipmentReq(code, "设备 " + code, "测试间", true, 12)).id();
    }

    private EquipmentService.EquipmentView calibrate(Long id, LocalDate on, CalibrationResult result, LocalDate nextDue) {
        return equipment.calibrate(id, new EquipmentService.CalibrationReq(on, result, result == CalibrationResult.PASS ? "C-1" : null, nextDue, result == CalibrationResult.PASS ? null : "超差"));
    }

    @Test
    void equipmentNeedsARealCalibrationAndOnlyTheLatestCounts() {
        LocalDate today = time.today();
        Long id = newEquipment("EQ-T1");
        assertThat(equipment.list().stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow().usable()).isFalse();
        assertThatThrownBy(() -> calibrate(id, today, CalibrationResult.PASS, today.plusMonths(13))).hasMessageContaining("最晚是");
        assertThat(calibrate(id, today, CalibrationResult.PASS, today.plusMonths(6)).nextDue()).isEqualTo(today.plusMonths(6));
        // 补登去年的合格记录，不把到期日改回去
        var v = calibrate(id, today.minusMonths(11), CalibrationResult.PASS, null);
        assertThat(v.nextDue()).isEqualTo(today.plusMonths(6));
        assertThat(v.usable()).isTrue();
        // 补登以前的不合格：生成偏差，但之后校准过，不停用
        assertThat(calibrate(id, today.minusMonths(5), CalibrationResult.FAIL, null).status()).isEqualTo(EquipmentStatus.IN_USE);
        assertThat(deviations.open()).anyMatch(d -> d.title().contains("EQ-T1") && d.description().contains("到下次合格（" + today + "）为止"));
    }

    @Test
    void stoppedEquipmentComesBackOnlyTheRightWay() {
        LocalDate today = time.today();
        Long id = newEquipment("EQ-T2");
        calibrate(id, today.minusDays(3), CalibrationResult.PASS, null);
        equipment.stop(id, new EquipmentService.StopReq("主轴维修"));
        // 生产岗登记一条合格校准，不能让人工停用的设备恢复
        var v = calibrate(id, today, CalibrationResult.PASS, null);
        assertThat(v.status()).isEqualTo(EquipmentStatus.STOPPED);
        assertThat(v.stopReason()).isEqualTo("主轴维修");
        assertThat(equipment.resume(id).status()).isEqualTo(EquipmentStatus.IN_USE);
        // 校准不合格：没有新的合格校准，质量部门也不能启用
        assertThat(calibrate(id, today, CalibrationResult.FAIL, null).status()).isEqualTo(EquipmentStatus.STOPPED);
        assertThatThrownBy(() -> equipment.resume(id)).hasMessageContaining("重新校准");
        // 补登一条更早的合格记录也不行
        assertThat(calibrate(id, today.minusDays(1), CalibrationResult.PASS, null).status()).isEqualTo(EquipmentStatus.STOPPED);
        assertThat(calibrate(id, today, CalibrationResult.PASS, null).status()).isEqualTo(EquipmentStatus.IN_USE);
    }

    @Test
    void failedCalibrationListsEveryAffectedOrder() {
        Long id = newEquipment("EQ-T3");
        Long template = issued();
        for (int i = 0; i < 100; i++) {
            jdbc.update("insert into mfg_order (mo_no, mo_type, factory_id, fg_item_id, product_id, stage, planned_qty, planned_date, status, created_by, created_at, approval_status, revision_no) "
                    + "select concat('MO-AFFECTED-', ?), mo_type, factory_id, fg_item_id, product_id, stage, planned_qty, planned_date, 'CANCELLED', created_by, created_at, approval_status, revision_no from mfg_order where id = ?", 1000 + i, template);
            jdbc.update("insert into batch_record_step (mo_id, step_no, name, critical, status, requires_equipment, equipment_id, done_at) select id, 1, '乳化', false, 'DONE', true, ?, ? from mfg_order where mo_no = concat('MO-AFFECTED-', ?)",
                    id, time.now(), 1000 + i);
        }
        var v = calibrate(id, time.today(), CalibrationResult.FAIL, null);
        assertThat(deviations.open().stream().filter(d -> d.title().contains("EQ-T3")).findFirst().orElseThrow().description()).contains("100 张").contains("超差");
        var all = equipment.affectedOrders(id, v.calibrations().get(0).id());
        assertThat(all).hasSize(100).allMatch(o -> o.steps().equals("1 乳化"));
        jdbc.update("delete from batch_record_step where equipment_id = ?", id);
        jdbc.update("delete from mfg_order where mo_no like 'MO-AFFECTED-%'");
        production.cancel(template, new ProductionService.CancelReq("测试"));
    }

    // ---------- 清场和退料 ----------

    @Test
    void oneAreaServesOneOrderAtATime() {
        Long area = own.area("占用测试间");
        Long a = issued();
        Long b = issued();
        own.clear(a, ClearancePhase.BEFORE, area);
        String noA = production.detail(a).mo().moNo();
        assertThatThrownBy(() -> own.clear(b, ClearancePhase.BEFORE, area)).hasMessageContaining("还在做 " + noA);
        steps(a, 1, 5);
        assertThatThrownBy(() -> own.clear(a, ClearancePhase.AFTER, own.area("别的房间"))).hasMessageContaining("占用测试间");
        own.clear(a, ClearancePhase.AFTER, area);
        production.complete(a, complete("100", null, null, null));
        // 上批产品自动带出
        var rec = own.clear(b, ClearancePhase.BEFORE, area);
        assertThat(rec.clearances().get(0).prevProduct()).contains(out(a).getBatchNo());
        // 做到一半整批报废：照样要清场，区域才能给下一张单
        steps(b, 1, 1);
        exceptions.scrapOrder(b, new OrderExceptionService.ScrapOrderReq("乳化失败", "-"), user("qa1"));
        Long c = issued();
        assertThatThrownBy(() -> own.clear(c, ClearancePhase.BEFORE, area)).hasMessageContaining("还在做");
        assertThat(own.clear(b, ClearancePhase.AFTER, area).moStatus()).isEqualTo(MoStatus.SCRAPPED);
        own.clear(c, ClearancePhase.BEFORE, area);
    }

    @Test
    void returnsWaitForQualityAndNothingMovesAfterFinalClearance() {
        Long area = own.area("退料测试间");
        Long mo = issued();
        MfgIssue row = issues.findByMoIdOrderByIdAsc(mo).get(0);
        BigDecimal stock = inventory.onHand(row.getBatchId());
        var ask = new ProductionService.ReturnMaterialReq(row.getBatchId(), row.getWarehouseId(), row.getQty(), "没用完");
        assertThat(production.returnMaterial(mo, ask).returns()).singleElement().matches(r -> r.status() == MaterialReturnStatus.PENDING);
        assertThat(inventory.onHand(row.getBatchId())).isEqualByComparingTo(stock);
        assertThatThrownBy(() -> production.returnMaterial(mo, ask)).hasMessageContaining("还能退 0");
        assertThat(dashboard.summary().todos()).extracting(DashboardService.Todo::kind).contains("MATERIAL_RETURN");
        own.clear(mo, ClearancePhase.BEFORE, area);
        steps(mo, 1, 5);
        assertThatThrownBy(() -> own.clear(mo, ClearancePhase.AFTER, area)).hasMessageContaining("余料退库");
        Long first = returns.pending().stream().filter(r -> r.moId().equals(mo)).findFirst().orElseThrow().id();
        assertThatThrownBy(() -> returns.decide(mo, first, new MaterialReturnService.DecideReq(true, null, "-"), user("prod1"))).hasMessageContaining("申请人以外");
        assertThatThrownBy(() -> returns.decide(mo, first, new MaterialReturnService.DecideReq(false, null, "-"), user("qa1"))).hasMessageContaining("为什么不能退回");
        returns.decide(mo, first, new MaterialReturnService.DecideReq(false, "包装已开封受潮，按废料处理", "-"), user("qa1"));
        assertThat(inventory.onHand(row.getBatchId())).isEqualByComparingTo(stock);

        var part = new ProductionService.ReturnMaterialReq(row.getBatchId(), row.getWarehouseId(), new BigDecimal("0.01"), "没用完");
        Long second = production.returnMaterial(mo, part).returns().get(0).id();
        returns.decide(mo, second, new MaterialReturnService.DecideReq(true, null, "-"), user("qa1"));
        assertThat(inventory.onHand(row.getBatchId())).isEqualByComparingTo(stock.add(new BigDecimal("0.01")));

        own.clear(mo, ClearancePhase.AFTER, area);
        assertThatThrownBy(() -> production.returnMaterial(mo, part)).hasMessageContaining("已经做过完工后清场");
        assertThatThrownBy(() -> production.supplement(mo, new ProductionService.SupplementReq(row.getItemId(), BigDecimal.ONE, "补"))).hasMessageContaining("已经做过完工后清场");
        var voided = mes.voidFinalClearance(mo, new MesService.VoidReq("还要补一瓶", "-"), user("qa1"));
        assertThat(voided.voided()).singleElement().matches(c -> "还要补一瓶".equals(c.voidReason()));
        assertThat(voided.missing()).contains("完工后清场未确认");
        production.supplement(mo, new ProductionService.SupplementReq(row.getItemId(), new BigDecimal("0.01"), "补"));
        own.clear(mo, ClearancePhase.AFTER, area);
        production.complete(mo, complete("100", null, null, null));
    }

    @Test
    void frozenMaterialIsShownWhileProducing() {
        Long mo = issued();
        own.clear(mo, ClearancePhase.BEFORE, own.area("冻结测试间"));
        assertThat(mes.record(mo).materialProblems()).isEmpty();
        MfgIssue row = issues.findByMoIdOrderByIdAsc(mo).get(0);
        String batchNo = batches.findById(row.getBatchId()).orElseThrow().getBatchNo();
        jdbc.update("update batch set status = 'FROZEN' where id = ?", row.getBatchId());
        try {
            assertThat(mes.record(mo).materialProblems()).singleElement().asString().contains(batchNo).contains("已冻结");
            steps(mo, 1, 1);
            assertThat(audit("批记录执行工序")).contains("物料提醒").contains(batchNo);
        } finally {
            jdbc.update("update batch set status = 'RELEASED' where id = ?", row.getBatchId());
        }
    }
}
