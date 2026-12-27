package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.mes.Equipment;
import com.cosmetic.scm.mes.EquipmentRepository;
import com.cosmetic.scm.qms.RetainSample;
import com.cosmetic.scm.qms.RetainSampleRepository;
import com.cosmetic.scm.quality.BatchInspection;
import com.cosmetic.scm.quality.BatchInspectionRepository;
import com.cosmetic.scm.quality.OosInvestigation;
import com.cosmetic.scm.quality.OosInvestigationRepository;
import com.cosmetic.scm.quality.QualityDecision;
import com.cosmetic.scm.quality.QualityDecisionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** V109 QMS 质量与合规完整性增强集成测试。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-v109;MODE=MySQL;DB_CLOSE_DELAY=-1")
class V109QmsCompletenessTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired BatchRepository batches;
    @Autowired ItemRepository items;
    @Autowired PartnerRepository partners;
    @Autowired EquipmentRepository equipments;
    @Autowired RetainSampleRepository retains;
    @Autowired BatchInspectionRepository inspections;
    @Autowired QualityDecisionRepository decisions;
    @Autowired OosInvestigationRepository oosRepo;

    private String login(String u) throws Exception {
        String password = "admin".equals(u) ? "Admin@123456" : PWD;
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", u, "password", password))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("token").asText();
    }

    @Test
    void p0_1_gmpSelfCheckActual2022Has67Items() throws Exception {
        String qa = login("qa1");

        // 1. 查询自查版本清单，确认包含 24 项委托版与 67 项实际生产版
        JsonNode editions = json.readTree(mvc.perform(get("/api/qms/self-checks/editions")
                        .header("Authorization", "Bearer " + qa))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(editions.isArray()).isTrue();
        boolean hasEntrust = false;
        boolean hasActual = false;
        for (JsonNode e : editions) {
            if ("ENTRUSTED_2022".equals(e.get("code").asText()) && e.get("count").asInt() == 24) hasEntrust = true;
            if ("ACTUAL_2022".equals(e.get("code").asText()) && e.get("count").asInt() == 67) hasActual = true;
        }
        assertThat(hasEntrust).isTrue();
        assertThat(hasActual).isTrue();

        // 2. 若演示数据已有进行中的自查则先作废，再发起 ACTUAL_2022 实际生产版自查，应自动生成 67 项检查明细
        JsonNode existing = json.readTree(mvc.perform(get("/api/qms/self-checks")
                        .header("Authorization", "Bearer " + qa))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        for (JsonNode row : existing) {
            String st = row.get("status").asText();
            if ("DRAFT".equals(st) || "SUBMITTED".equals(st)) {
                mvc.perform(post("/api/qms/self-checks/" + row.get("id").asLong() + "/cancel")
                                .header("Authorization", "Bearer " + qa)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsString(Map.of("note", "V109测试清理进行中自查"))))
                        .andExpect(status().isOk());
            }
        }
        JsonNode created = json.readTree(mvc.perform(post("/api/qms/self-checks")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "periodFrom", LocalDate.now().minusMonths(6).toString(),
                                "periodTo", LocalDate.now().toString(),
                                "scope", "V109实际生产全厂GMP自查",
                                "edition", "ACTUAL_2022"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.check.editionLabel").value("化妆品生产质量管理规范检查要点（实际生产版）"))
                .andReturn().getResponse().getContentAsString());
        assertThat(created.get("items").size()).isEqualTo(67);
    }

    private JsonNode findPolicy(String token, String code) throws Exception {
        JsonNode list = json.readTree(mvc.perform(get("/api/golive/qms")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        for (JsonNode n : list) {
            if (code.equals(n.get("code").asText())) return n;
        }
        throw new AssertionError("Missing policy: " + code);
    }

    @Test
    void p0_2_qmsPolicyProposeAndQsoReview() throws Exception {
        String qa = login("qa1");
        String qso = login("qso1");

        JsonNode initial = findPolicy(qa, "QSO_ENFORCE_AUTHORITY");
        boolean orig = initial.get("enforced").asBoolean();
        boolean target = !orig;

        // QA 申请切换 QSO_ENFORCE_AUTHORITY
        mvc.perform(post("/api/golive/qms/QSO_ENFORCE_AUTHORITY")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("enabled", target, "reason", "V109测试切换QSO强校验"))))
                .andExpect(status().isOk());
        JsonNode pending = findPolicy(qa, "QSO_ENFORCE_AUTHORITY");
        assertThat(pending.get("proposed").asBoolean()).isEqualTo(target);
        String reqId = pending.get("requestId").asText();

        // QSO 批准生效
        mvc.perform(post("/api/golive/qms/QSO_ENFORCE_AUTHORITY/review")
                        .header("Authorization", "Bearer " + qso)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("requestId", reqId, "approve", true, "password", PWD))))
                .andExpect(status().isOk());
        assertThat(findPolicy(qa, "QSO_ENFORCE_AUTHORITY").get("enforced").asBoolean()).isEqualTo(target);

        // 恢复原值，避免影响后续测试
        mvc.perform(post("/api/golive/qms/QSO_ENFORCE_AUTHORITY")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("enabled", orig, "reason", "测试完毕恢复原值"))))
                .andExpect(status().isOk());
        String revReqId = findPolicy(qa, "QSO_ENFORCE_AUTHORITY").get("requestId").asText();
        mvc.perform(post("/api/golive/qms/QSO_ENFORCE_AUTHORITY/review")
                        .header("Authorization", "Bearer " + qso)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("requestId", revReqId, "approve", true, "password", PWD))))
                .andExpect(status().isOk());
        assertThat(findPolicy(qa, "QSO_ENFORCE_AUTHORITY").get("enforced").asBoolean()).isEqualTo(orig);
    }

    @Test
    void p0_3_oosTwoPhaseWorkflowAndCoaReport() throws Exception {
        String qa = login("qa1");
        String qso = login("qso1");

        // 找一个成品批次并创建一个不合格检验用于 OOS
        java.util.Set<Long> fgItemIds = items.findAll().stream()
                .filter(i -> i.getItemType() == ItemType.FG)
                .map(Item::getId)
                .collect(java.util.stream.Collectors.toSet());
        Batch fg = batches.findAll().stream()
                .filter(b -> fgItemIds.contains(b.getItemId()))
                .findFirst().orElseThrow();

        Long existingSpecId = inspections.findAll().stream()
                .map(BatchInspection::getSpecId)
                .filter(java.util.Objects::nonNull)
                .findFirst().orElse(1L);

        BatchInspection failIns = new BatchInspection();
        failIns.setInspectionNo("INS-V109-FAIL-" + System.nanoTime() % 100000);
        failIns.setBatchId(fg.getId());
        failIns.setSpecId(existingSpecId);
        failIns.setInspectedDate(LocalDate.now());
        failIns.setInspector("QA检验员");
        failIns.setPassed(false);
        failIns.setStatus(com.cosmetic.scm.domain.InspectionStatus.VALID);
        failIns.setNote("pH 实测超标，触发 OOS");
        failIns.setCreatedAt(java.time.LocalDateTime.now());
        failIns = inspections.save(failIns);

        // 1. 发起 OOS 调查（初始状态 OPEN）
        JsonNode opened = json.readTree(mvc.perform(post("/api/quality/oos")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("inspectionId", failIns.getId()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andReturn().getResponse().getContentAsString());
        long oosId = opened.get("id").asLong();

        // 2. Phase I 排除实验室偏差 -> 自动进入 Phase II 并生成 MAJOR 偏差
        JsonNode p1 = json.readTree(mvc.perform(post("/api/quality/oos/" + oosId + "/phase1")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "labErrorFound", false,
                                "labRootCause", "仪器校准与试剂均正常，排除实验室误差",
                                "retestPlan", "扩大取样复检3瓶"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phase").value("PHASE_II"))
                .andReturn().getResponse().getContentAsString());
        assertThat(p1.get("deviationNo").asText()).isNotBlank();

        // 3. Phase II 调查结论
        mvc.perform(post("/api/quality/oos/" + oosId + "/phase2")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "phase2Cause", "均质温度偏高导致乳化体系 pH 偏移",
                                "retestResult", "复检仍偏高，判定为工艺偏差"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phase2Cause").value("均质温度偏高导致乳化体系 pH 偏移"));

        // 4. QSO 签批关闭 OOS
        mvc.perform(post("/api/quality/oos/" + oosId + "/close")
                        .header("Authorization", "Bearer " + qso)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "conclusion", "确认为工艺偏差，批次转不合格品处置",
                                "retestResult", "复检不合格",
                                "password", PWD))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"));

        // 5. 校验已放行成品批次可生成 COA 报告
        Long releasedFgId = decisions.findAll().stream()
                .filter(d -> d.getStage() == com.cosmetic.scm.domain.QcStage.MARKET_RELEASE
                        && d.getDecision() == com.cosmetic.scm.domain.Decision.RELEASED)
                .map(QualityDecision::getBatchId)
                .findFirst().orElse(null);
        if (releasedFgId != null) {
            Batch releasedFg = batches.findById(releasedFgId).orElseThrow();
            mvc.perform(get("/api/quality/batches/" + releasedFg.getId() + "/coa")
                            .header("Authorization", "Bearer " + qa))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.batchNo").value(releasedFg.getBatchNo()));
        }
    }

    @Test
    void p0_4_majorRiskInstantReportAndDecisionClose() throws Exception {
        String qa = login("qa1");
        String admin = login("admin");
        String qso = login("qso1");

        // 1. 发起重大质量安全风险即时报告
        JsonNode created = json.readTree(mvc.perform(post("/api/qms/major-risks")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "riskSource", "DEVIATION",
                                "sourceNo", "DEV-V109-TEST",
                                "title", "灌装间洁净区压差异常风险",
                                "riskSummary", "灌装间压差连续下降，存在微生物污染风险",
                                "suggestedAction", "立即暂停灌装并隔离当班半成品",
                                "stopSuggested", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REPORTED"))
                .andReturn().getResponse().getContentAsString());
        long riskId = created.get("id").asLong();

        // 2. 法定代表人（管理员）批示决策
        mvc.perform(post("/api/qms/major-risks/" + riskId + "/decide")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "opinion", "同意立即停产排查并全面消毒",
                                "stopApproved", true,
                                "password", "Admin@123456"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DECIDED"))
                .andExpect(jsonPath("$.stopApproved").value(true));

        // 3. QSO 签批关闭
        mvc.perform(post("/api/qms/major-risks/" + riskId + "/close")
                        .header("Authorization", "Bearer " + qso)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("password", PWD))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"));
    }

    @Test
    void p1_1_deviationEscalateExtendLinkBatchesVoidAndComplaintCapaVoid() throws Exception {
        String qa = login("qa1");
        String qso = login("qso1");

        Batch b = batches.findAll().stream().findFirst().orElseThrow();

        // 1. 登记微小偏差 -> 升级为重大 -> 延期 -> 关联多批次 -> 作废
        JsonNode dev = json.readTree(mvc.perform(post("/api/qms/deviations")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "occurredDate", LocalDate.now().toString(),
                                "dueDate", LocalDate.now().plusDays(15).toString(),
                                "area", "PRODUCTION",
                                "level", "MINOR",
                                "title", "V109测试偏差",
                                "description", "称量复核记录漏签"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        long devId = dev.get("id").asLong();

        mvc.perform(post("/api/qms/deviations/" + devId + "/escalate")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("level", "MAJOR", "reason", "影响范围扩大至多批"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.level").value("MAJOR"));

        mvc.perform(post("/api/qms/deviations/" + devId + "/extend")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("newDueDate", LocalDate.now().plusDays(40).toString(), "reason", "等待第三方检测报告"))))
                .andExpect(status().isOk());

        mvc.perform(post("/api/qms/deviations/" + devId + "/link-batches")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("batchNos", List.of(b.getBatchNo())))))
                .andExpect(status().isOk());

        mvc.perform(post("/api/qms/deviations/" + devId + "/void")
                        .header("Authorization", "Bearer " + qso)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("reason", "重复录入测试作废", "password", PWD))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VOIDED"));

        // 2. 投诉 -> 转 CAPA -> CAPA 延期 -> 投诉作废
        Item fgItem = items.findAll().stream().filter(i -> i.getItemType() == ItemType.FG).findFirst().orElseThrow();
        JsonNode comp = json.readTree(mvc.perform(post("/api/complaints")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "receivedDate", LocalDate.now().toString(),
                                "channel", "电商平台",
                                "itemId", fgItem.getId(),
                                "category", "QUALITY",
                                "severity", "NORMAL",
                                "description", "V109测试客诉：泵头按压不畅"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        long compId = comp.get("id").asLong();

        JsonNode capa = json.readTree(mvc.perform(post("/api/qms/complaints/" + compId + "/capa")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "sourceType", "COMPLAINT",
                                "actionType", "CORRECTIVE",
                                "description", "加严泵头来料抽检方案",
                                "owner", "QA负责人",
                                "dueDate", LocalDate.now().plusDays(20).toString()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceType").value("COMPLAINT"))
                .andReturn().getResponse().getContentAsString());
        long capaId = capa.get("id").asLong();

        mvc.perform(post("/api/qms/capas/" + capaId + "/extend")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("newDueDate", LocalDate.now().plusDays(35).toString(), "reason", "等待模具整改"))))
                .andExpect(status().isOk());

        mvc.perform(post("/api/complaints/" + compId + "/void")
                        .header("Authorization", "Bearer " + qso)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("reason", "测试客诉作废", "password", PWD))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VOIDED"));
    }

    @Test
    void p1_2_p2_equipmentMaintAuditPlanAndAuditLogReview() throws Exception {
        String qa = login("qa1");
        String qso = login("qso1");

        // 1. 设备维护/维修/清洁记录
        Equipment eq = equipments.findAll().stream().findFirst().orElseThrow();
        mvc.perform(post("/api/equipment/" + eq.getId() + "/maintenance")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "kind", "PM",
                                "recordDate", LocalDate.now().toString(),
                                "nextDue", LocalDate.now().plusMonths(3).toString(),
                                "content", "更换密封圈与润滑保养",
                                "result", "PASS",
                                "performer", "设备工程师",
                                "verifiedBy", "QA复核"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("PM"));

        JsonNode maints = json.readTree(mvc.perform(get("/api/equipment/" + eq.getId() + "/maintenance")
                        .header("Authorization", "Bearer " + qa))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(maints.size()).isGreaterThanOrEqualTo(1);

        // 2. 年度供应商审核计划创建与取消
        Partner p = partners.findAll().stream().findFirst().orElseThrow();
        JsonNode plan = json.readTree(mvc.perform(post("/api/qms/audit-plans")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "planYear", LocalDate.now().getYear() + 1,
                                "partnerId", p.getId(),
                                "plannedMonth", 6,
                                "auditType", "ROUTINE",
                                "note", "年度例行现场审核"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PLANNED"))
                .andReturn().getResponse().getContentAsString());
        long planId = plan.get("id").asLong();

        mvc.perform(post("/api/qms/audit-plans/" + planId + "/cancel")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("note", "测试取消"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        // 3. 电子记录审计追踪定期复核
        mvc.perform(post("/api/qms/records/audit-reviews")
                        .header("Authorization", "Bearer " + qso)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "reviewDate", LocalDate.now().toString(),
                                "periodFrom", LocalDate.now().minusMonths(1).toString(),
                                "periodTo", LocalDate.now().toString(),
                                "abnormalFound", false,
                                "resolution", "审计追踪完整，无异常篡改"))))
                .andExpect(status().isOk());

        JsonNode ledger = json.readTree(mvc.perform(get("/api/qms/records")
                        .header("Authorization", "Bearer " + qso))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(ledger.get("auditReviews").size()).isGreaterThanOrEqualTo(1);
    }
}
