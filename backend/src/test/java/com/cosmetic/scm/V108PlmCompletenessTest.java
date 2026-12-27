package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.FilingChangeItem;
import com.cosmetic.scm.domain.RetainSiteKind;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.TestCategory;
import com.cosmetic.scm.domain.rules.RenewalRule;
import com.cosmetic.scm.domain.rules.RetainSiteRule;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.plm.FormulaCostService;
import com.cosmetic.scm.plm.FormulaVersionRepository;
import com.cosmetic.scm.plm.ProductEvidence;
import com.cosmetic.scm.plm.WorkdayCalendarService;
import com.cosmetic.scm.security.Capability;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** V108 PLM 完整性增强（完整版安评、五维分类与 pH、进口边界、实验室分相配方、标准中文名、RD/RA 角色、综合成本、法定节假日历）集成测试。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-v108;MODE=MySQL;DB_CLOSE_DELAY=-1")
class V108PlmCompletenessTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ItemRepository items;
    @Autowired FormulaVersionRepository versions;
    @Autowired ProductEvidence productEvidence;
    @Autowired WorkdayCalendarService workdayCalendarService;

    private String login(String u) throws Exception {
        String password = "admin".equals(u) ? "Admin@123456" : PWD;
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", u, "password", password))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("token").asText();
    }

    @Test
    void p0_1_safetyAssessorAndFullSafetyAssessmentValidation() throws Exception {
        String qa = login("qa1");
        String qso = login("qso1");

        // 1. 从业年限不足 5 年被拒绝
        mvc.perform(post("/api/plm/assessors").header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "name", "新人评估员",
                                "qualification", "应用化学本科",
                                "experienceYears", 3))))
                .andExpect(status().isBadRequest());

        // 2. 合法评估人员登记成功
        JsonNode assessor = json.readTree(mvc.perform(post("/api/plm/assessors").header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "name", "张安评",
                                "qualification", "毒理学硕士",
                                "experienceYears", 8,
                                "certNo", "SA-2026-001",
                                "validUntil", LocalDate.now().plusYears(2).toString()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.experienceYears").value(8))
                .andReturn().getResponse().getContentAsString());
        long assessorId = assessor.get("id").asLong();

        // 选一个有生效配方的成品
        Item fg = items.findAll().stream()
                .filter(i -> i.getItemType().name().equals("FG") && i.getMainItemId() == null)
                .findFirst().orElseThrow();

        // 3. 完整版安评缺少防腐挑战/相容性结论时签批被拦截
        JsonNode incompleteDoc = json.readTree(mvc.perform(post("/api/compliance/docs").header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "fgItemId", fg.getId(),
                                "docType", "SAFETY",
                                "title", "V108完整版安评（缺项）",
                                "evaluator", "张安评",
                                "docDate", LocalDate.now().toString(),
                                "assessorId", assessorId,
                                "safetyVersion", "FULL"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        long badDocId = incompleteDoc.get("id").asLong();

        mvc.perform(MockMvcRequestBuilders.multipart("/api/attachments")
                        .file(new MockMultipartFile("file", "sa.pdf", "application/pdf", "%PDF-1.4 test".getBytes()))
                        .param("ownerType", "COMPLIANCE_DOC")
                        .param("ownerId", String.valueOf(badDocId))
                        .header("Authorization", "Bearer " + qa))
                .andExpect(status().isOk());

        mvc.perform(post("/api/compliance/docs/" + badDocId + "/approve").header("Authorization", "Bearer " + qso)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("password", PWD))))
                .andExpect(status().isBadRequest());

        // 4. 完整版安评补齐防腐挑战与包材相容性结论后签批通过
        Map<String, Object> okBody = Map.ofEntries(
                Map.entry("fgItemId", fg.getId()),
                Map.entry("docType", "SAFETY"),
                Map.entry("title", "V108完整版安评（完整）"),
                Map.entry("evaluator", "张安评"),
                Map.entry("docDate", LocalDate.now().toString()),
                Map.entry("assessorId", assessorId),
                Map.entry("safetyVersion", "FULL"),
                Map.entry("preservativeStatus", "PASS"),
                Map.entry("preservativeBasis", "防腐挑战报告 PT-2026-01"),
                Map.entry("compatibilityStatus", "WAIVED"),
                Map.entry("compatibilityBasis", "玻璃瓶惰性包装豁免"));
        JsonNode okDoc = json.readTree(mvc.perform(post("/api/compliance/docs").header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(okBody)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assessorName").value("张安评"))
                .andExpect(jsonPath("$.safetyVersion").value("FULL"))
                .andReturn().getResponse().getContentAsString());
        long okDocId = okDoc.get("id").asLong();

        mvc.perform(MockMvcRequestBuilders.multipart("/api/attachments")
                        .file(new MockMultipartFile("file", "sa-ok.pdf", "application/pdf", "%PDF-1.4 ok".getBytes()))
                        .param("ownerType", "COMPLIANCE_DOC")
                        .param("ownerId", String.valueOf(okDocId))
                        .header("Authorization", "Bearer " + qa))
                .andExpect(status().isOk());

        mvc.perform(post("/api/compliance/docs/" + okDocId + "/approve").header("Authorization", "Bearer " + qso)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("password", PWD))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    @Test
    void p0_2_and_p0_3_phLeaveOnTriggersHumanSafetyAndImportedBoundaryExists() throws Exception {
        String admin = login("admin");
        String qso = login("qso1");

        // 创建驻留类低 pH 成品，验证 ProductEvidence 触发 HUMAN_SAFETY
        JsonNode fg = json.readTree(mvc.perform(post("/api/items").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.ofEntries(
                                Map.entry("code", "FG-V108-AHA"),
                                Map.entry("name", "V108果酸焕肤精华"),
                                Map.entry("itemType", "FG"),
                                Map.entry("unit", "瓶"),
                                Map.entry("shelfMonths", 36),
                                Map.entry("netG", 30),
                                Map.entry("categoryCode", "01-01-01-01-01"),
                                Map.entry("usageMethod", "LEAVE_ON"),
                                Map.entry("phMin", new BigDecimal("3.20")),
                                Map.entry("phMax", new BigDecimal("3.80"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.usageMethod").value("LEAVE_ON"))
                .andExpect(jsonPath("$.categoryCode").value("01-01-01-01-01"))
                .andReturn().getResponse().getContentAsString());
        long fgId = fg.get("id").asLong();

        // 录入首版配方并由 QSO 签批生效，以便 ProductEvidence 识别
        Item rm = items.findAll().stream().filter(i -> i.getItemType().name().equals("RM") && !i.isBanned()).findFirst().orElseThrow();
        mvc.perform(put("/api/boms/" + fgId).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("lines", List.of(Map.of(
                                "itemId", rm.getId(), "qtyPer", new BigDecimal("0.01"), "supplyMode", "BRAND"))))))
                .andExpect(status().isOk());
        long verId = versions.findByFgItemIdOrderByVersionNoDesc(fgId).get(0).getId();
        mvc.perform(post("/api/plm/versions/" + verId + "/approve").header("Authorization", "Bearer " + qso)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("password", PWD))))
                .andExpect(status().isOk());

        Item fgEntity = items.findById(fgId).orElseThrow();
        var ev = productEvidence.of(fgEntity);
        assertThat(ev).isNotNull();
        assertThat(ev.needs()).anySatisfy(n -> {
            assertThat(n.title()).contains(TestCategory.HUMAN_SAFETY.getLabel());
            assertThat(n.state()).isEqualTo(ProductEvidence.State.MISSING);
        });

        // P0-3：验证进口化妆品变更项 DOMESTIC_AGENT 存在
        assertThat(FilingChangeItem.DOMESTIC_AGENT.getLabel()).contains("境内责任人");
    }

    @Test
    void p1_1_labFormula100PctLockAndPromoteToDraft() throws Exception {
        String admin = login("admin");
        String qa = login("qa1");

        JsonNode rm1 = json.readTree(mvc.perform(post("/api/items").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "code", "RM-V108-AQUA",
                                "name", "去离子水(研发)",
                                "stdCnName", "水",
                                "itemType", "RM",
                                "unit", "kg",
                                "inci", "AQUA",
                                "stdCost", new BigDecimal("2.00")))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode rm2 = json.readTree(mvc.perform(post("/api/items").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "code", "RM-V108-GLY",
                                "name", "甘油(研发)",
                                "stdCnName", "甘油",
                                "itemType", "RM",
                                "unit", "kg",
                                "inci", "GLYCERIN",
                                "stdCost", new BigDecimal("18.00")))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode fg = json.readTree(mvc.perform(post("/api/items").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "code", "FG-V108-LAB",
                                "name", "V108实验室转正成品",
                                "itemType", "FG",
                                "unit", "瓶",
                                "shelfMonths", 36,
                                "netG", 50))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long fgId = fg.get("id").asLong();

        JsonNode npd = json.readTree(mvc.perform(post("/api/npd/projects").header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "name", "V108分相研发项目",
                                "category", "精华",
                                "filingType", "GENERAL",
                                "targetLaunch", LocalDate.now().plusMonths(6).toString()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long projectId = npd.get("project").get("id").asLong();

        mvc.perform(post("/api/npd/projects/" + projectId + "/approve").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk());
        mvc.perform(post("/api/npd/projects/" + projectId + "/link").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("fgItemId", fgId))))
                .andExpect(status().isOk());

        // 1. 合计 95% 时锁定被拒绝
        JsonNode f95 = json.readTree(mvc.perform(post("/api/npd/projects/" + projectId + "/lab-formulas")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", "第1轮试样",
                                "targetNetG", 50,
                                "lines", List.of(
                                        Map.of("phase", "A", "itemId", rm1.get("id").asLong(), "ingredientName", "水", "pct", 90),
                                        Map.of("phase", "B", "itemId", rm2.get("id").asLong(), "ingredientName", "甘油", "pct", 5))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pctComplete").value(false))
                .andReturn().getResponse().getContentAsString());
        long labId = f95.get("id").asLong();

        mvc.perform(post("/api/npd/projects/" + projectId + "/lab-formulas/" + labId + "/lock")
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isBadRequest());

        // 2. 修改为 100% 后锁定成功并转正式配方草稿
        mvc.perform(put("/api/npd/projects/" + projectId + "/lab-formulas/" + labId)
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", "第1轮定版",
                                "targetNetG", 50,
                                "processParams", "A相80℃溶解，B相45℃均质",
                                "lines", List.of(
                                        Map.of("phase", "A", "itemId", rm1.get("id").asLong(), "ingredientName", "水", "pct", 92),
                                        Map.of("phase", "B", "itemId", rm2.get("id").asLong(), "ingredientName", "甘油", "pct", 8))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pctComplete").value(true));

        mvc.perform(post("/api/npd/projects/" + projectId + "/lab-formulas/" + labId + "/lock")
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LOCKED"));

        mvc.perform(post("/api/npd/projects/" + projectId + "/lab-formulas/" + labId + "/promote")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("changeNote", "实验室配方定版转正"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fgItemId").value(fgId))
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test
    void p1_3_p1_4_p2_2_rolesComprehensiveCostAndWorkdayCalendar() throws Exception {
        // P1-3：RD 与 RA 角色定义及 Capability 覆盖
        assertThat(Role.RD.getLabel()).isEqualTo("研发");
        assertThat(Role.RA.getLabel()).isEqualTo("法规注册");
        assertThat(Capability.VIEW_FORMULA.roles()).contains("ROLE_RD", "ROLE_RA");
        assertThat(Capability.EXPORT_GOLIVE.roles()).contains("ROLE_RD", "ROLE_RA");

        // P1-4：综合成本试算（原料 + 损耗 + 包材 + 加工费 + 毛利率）
        String admin = login("admin");
        Item rm = items.findAll().stream().filter(i -> i.getItemType().name().equals("RM") && !i.isBanned()).findFirst().orElseThrow();
        mvc.perform(post("/api/plm/formula-cost").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "netG", 50,
                                "basis", FormulaCostService.Basis.STANDARD.name(),
                                "lines", List.of(Map.of("itemId", rm.getId(), "qtyPer", new BigDecimal("0.05"), "quotePrice", new BigDecimal("100"))),
                                "lossPct", new BigDecimal("5"),
                                "packagingCost", new BigDecimal("4.50"),
                                "processingFee", new BigDecimal("2.25"),
                                "targetPrice", new BigDecimal("24.00")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rawCost").value(5.0))
                .andExpect(jsonPath("$.lossCost").value(0.25))
                .andExpect(jsonPath("$.totalUnitCost").value(12.0))
                .andExpect(jsonPath("$.grossMarginPct").value(50.0));

        // P2-2：法定节假日历维护与工作日规则顺延
        LocalDate holiday = LocalDate.of(2027, 10, 1);
        mvc.perform(post("/api/plm/workdays").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "calDate", holiday.toString(),
                                "kind", "HOLIDAY",
                                "name", "国庆节"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("HOLIDAY"));

        var sets = workdayCalendarService.sets();
        assertThat(sets.holidays()).contains(holiday);

        // 验证 RetainSiteRule 在包含法定节假日时顺延
        LocalDate base = LocalDate.of(2027, 9, 28);
        LocalDate withoutHoliday = RetainSiteRule.deadline(RetainSiteKind.OTHER_PREMISES, base);
        LocalDate withHoliday = RetainSiteRule.deadline(RetainSiteKind.OTHER_PREMISES, base, Set.of(holiday), Set.of());
        assertThat(withHoliday).isAfter(withoutHoliday);

        // 验证 RenewalRule 在包含法定节假日时也正确回推（2027-10-01 落在 2027-11-10 前 30 个工作日窗口内）
        LocalDate expiry = LocalDate.of(2027, 11, 10);
        LocalDate closesNoHol = RenewalRule.window(expiry).closesOn();
        LocalDate closesWithHol = RenewalRule.window(expiry, Set.of(holiday), Set.of()).closesOn();
        assertThat(closesWithHol).isBefore(closesNoHol);

        // 清理测试节假日
        mvc.perform(delete("/api/plm/workdays/" + holiday).header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk());
    }
}
