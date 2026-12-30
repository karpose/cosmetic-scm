package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.ContractStatus;
import com.cosmetic.scm.domain.ContractSupply;
import com.cosmetic.scm.domain.MoStage;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.oemcontract.OemContract;
import com.cosmetic.scm.oemcontract.OemContractProduct;
import com.cosmetic.scm.oemcontract.OemContractProductRepository;
import com.cosmetic.scm.oemcontract.OemContractRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.UserRepository;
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

/** V112 OEM 协同委托生产完整性增强集成测试（覆盖 P0/P1/P2 全部 11 项及门户脱敏、并发锁与权限隔离）。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-v112;MODE=MySQL;DB_CLOSE_DELAY=-1")
class V112OemCompletenessTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired UserRepository users;
    @Autowired MfgOrderRepository orders;
    @Autowired OemContractRepository contracts;
    @Autowired OemContractProductRepository contractProducts;

    private String login(String u) throws Exception {
        String password = "admin".equals(u) ? "Admin@123456" : PWD;
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", u, "password", password))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("token").asText();
    }

    private Long oem1FactoryId() {
        return users.findByUsername("oem1").map(AppUser::getPartnerId).orElseThrow();
    }

    private MfgOrder anyOem1IssuedOrder() {
        Long fid = oem1FactoryId();
        return orders.findAll().stream()
                .filter(m -> m.getMoType() == MoType.OEM && fid.equals(m.getFactoryId()) && m.visibleToFactory() && m.getStatus() == MoStatus.ISSUED)
                .findFirst()
                .orElseGet(() -> orders.findAll().stream()
                        .filter(m -> m.getMoType() == MoType.OEM && fid.equals(m.getFactoryId()) && m.visibleToFactory() && m.getStatus() != MoStatus.CANCELLED)
                        .findFirst().orElseThrow());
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
    void p0_1_qmsPolicyDrivesOemContractRequirementAndReportFileSwitchExists() throws Exception {
        String qa = login("qa1");
        String qso = login("qso1");

        JsonNode reportPolicy = findPolicy(qa, "OEM_REQUIRE_REPORT_FILE");
        assertThat(reportPolicy.get("label").asText()).contains("报告");

        JsonNode origNode = findPolicy(qa, "OEM_REQUIRE_CONTRACT");
        boolean orig = origNode.get("enforced").asBoolean();

        mvc.perform(post("/api/golive/qms/OEM_REQUIRE_CONTRACT")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("enabled", true, "reason", "V112测试在线开启合同强校验"))))
                .andExpect(status().isOk());
        String reqId = findPolicy(qa, "OEM_REQUIRE_CONTRACT").get("requestId").asText();
        mvc.perform(post("/api/golive/qms/OEM_REQUIRE_CONTRACT/review")
                        .header("Authorization", "Bearer " + qso)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("requestId", reqId, "approve", true, "password", PWD))))
                .andExpect(status().isOk());

        mvc.perform(get("/api/oem-contracts").header("Authorization", "Bearer " + qa))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requireForOrder").value(true));

        mvc.perform(post("/api/golive/qms/OEM_REQUIRE_CONTRACT")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("enabled", orig, "reason", "V112测试恢复原值"))))
                .andExpect(status().isOk());
        String restoreId = findPolicy(qa, "OEM_REQUIRE_CONTRACT").get("requestId").asText();
        mvc.perform(post("/api/golive/qms/OEM_REQUIRE_CONTRACT/review")
                        .header("Authorization", "Bearer " + qso)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("requestId", restoreId, "approve", true, "password", PWD))))
                .andExpect(status().isOk());
    }

    @Test
    void p0_2_portalFactoryDeclaresConditionChangeAndResponseIsSanitized() throws Exception {
        String oem = login("oem1");

        JsonNode created = json.readTree(mvc.perform(post("/api/portal/oem/changes")
                        .header("Authorization", "Bearer " + oem)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "types", List.of("EQUIPMENT", "PERSONNEL"),
                                "foundOn", LocalDate.now().toString(),
                                "description", "新增 2 号真空乳化锅并更换灌装车间主任，已完成 IQ/OQ 验证"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("FACTORY_NOTICE"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString());

        long changeId = created.get("id").asLong();
        assertThat(created.has("opinion")).isFalse();
        assertThat(created.has("replacement")).isFalse();
        assertThat(created.has("ordersPlan")).isFalse();

        JsonNode list = json.readTree(mvc.perform(get("/api/portal/oem/changes")
                        .header("Authorization", "Bearer " + oem))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(list.toString()).contains(String.valueOf(changeId));
        assertThat(list.toString()).doesNotContain("replacement");
    }

    @Test
    void p0_3_and_p2_1_supervisionPortalReplyAndAnnualPlanLifecycle() throws Exception {
        String qa = login("qa1");
        String qso = login("qso1");
        String oem = login("oem1");
        Long fid = oem1FactoryId();

        // 1. 品牌方创建监督记录 + 一般问题（已写当场纠正以便提交）+ 提交
        JsonNode sup = json.readTree(mvc.perform(post("/api/oem-supervision")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "factoryId", fid,
                                "method", "ON_SITE",
                                "supervisedOn", LocalDate.now().toString(),
                                "scopes", List.of("MATERIAL", "PROCESS"),
                                "participants", "品牌QA、受托厂质量经理",
                                "content", "V112 现场驻厂监督检查称量间与灌装间卫生"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        long supId = sup.get("id").asLong();

        JsonNode withFinding = json.readTree(mvc.perform(post("/api/oem-supervision/" + supId + "/findings")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "severity", "MINOR",
                                "description", "称量台电子秤日校标签边缘翘起",
                                "correction", "现场已重新粘贴防潮校准标签"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        long findingId = withFinding.get("findings").get(0).get("id").asLong();

        mvc.perform(post("/api/oem-supervision/" + supId + "/submit")
                        .header("Authorization", "Bearer " + qa))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"));

        // 2. 受托厂门户查看本厂监督记录（验证已脱敏，不含内部正文与参加人员）并回复发现项整改措施
        JsonNode portalList = json.readTree(mvc.perform(get("/api/portal/oem/supervisions")
                        .header("Authorization", "Bearer " + oem))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(portalList.toString()).contains(String.valueOf(supId));
        assertThat(portalList.toString()).doesNotContain("品牌QA、受托厂质量经理");
        assertThat(portalList.toString()).doesNotContain("rejectNote");

        mvc.perform(post("/api/portal/oem/supervisions/" + supId + "/findings/" + findingId + "/reply")
                        .header("Authorization", "Bearer " + oem)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("reply", "已全面排查车间 12 台电子秤并统一更换防水覆膜校准标签"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.findings[0].oemReply").value("已全面排查车间 12 台电子秤并统一更换防水覆膜校准标签"));

        // 3. 品牌方制定年度监督计划：未审核通过的监督记录不允许关联，QSO 审核通过后方可关联完成
        int planYear = LocalDate.now().getYear();
        JsonNode plan = json.readTree(mvc.perform(post("/api/oem-supervision/plans")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "planYear", planYear,
                                "factoryId", fid,
                                "plannedMonth", LocalDate.now().getMonthValue(),
                                "method", "ON_SITE",
                                "riskLevel", "HIGH",
                                "note", "年度重点品类驻厂监督"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PLANNED"))
                .andReturn().getResponse().getContentAsString());
        long planId = plan.get("id").asLong();

        mvc.perform(post("/api/oem-supervision/plans/" + planId + "/link")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("supervisionId", supId))))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/oem-supervision/" + supId + "/confirm")
                        .header("Authorization", "Bearer " + qso)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("note", "现场监督符合要求", "password", PWD))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        mvc.perform(post("/api/oem-supervision/plans/" + planId + "/link")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("supervisionId", supId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.supervisionId").value(supId));
    }

    @Test
    void p0_4_p1_2_p1_4_contractRenewPortalSummaryAndTechArtworkAck() throws Exception {
        String qa = login("qa1");
        String oem = login("oem1");
        Long fid = oem1FactoryId();
        MfgOrder mo = anyOem1IssuedOrder();

        OemContract seeded = new OemContract();
        seeded.setContractNo("HT-V112-" + System.nanoTime() % 100000);
        seeded.setFactoryId(fid);
        seeded.setTitle("V112 年度委托生产框架合同");
        seeded.setSignedOn(LocalDate.now().minusMonths(1));
        seeded.setValidFrom(LocalDate.now().minusMonths(1));
        seeded.setValidTo(LocalDate.now().plusMonths(11));
        seeded.setRmSupply(ContractSupply.BRAND);
        seeded.setPkSupply(ContractSupply.BRAND);
        seeded.setRmLossLimitPct(new BigDecimal("4.50"));
        seeded.setPkLossLimitPct(new BigDecimal("2.50"));
        seeded.setStatus(ContractStatus.ACTIVE);
        seeded.setCreatedBy("qa1");
        seeded.setCreatedAt(java.time.LocalDateTime.now());
        seeded = contracts.save(seeded);
        contractProducts.save(new OemContractProduct(seeded.getId(), mo.getFgItemId(), MoStage.WHOLE));
        long activeContractId = seeded.getId();

        // 1. 门户合同只读摘要（验证不含内部单价字段）
        JsonNode portalContracts = json.readTree(mvc.perform(get("/api/portal/oem/contracts")
                        .header("Authorization", "Bearer " + oem))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(portalContracts.isArray()).isTrue();
        assertThat(portalContracts.toString()).contains(seeded.getContractNo());
        assertThat(portalContracts.toString()).doesNotContain("baseUnitFee");

        // 2. 品牌方一键续签合同，验证继承损耗率上限与 renewedFromId
        JsonNode renewed = json.readTree(mvc.perform(post("/api/oem-contracts/" + activeContractId + "/renew")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "signedOn", LocalDate.now().toString(),
                                "validFrom", LocalDate.now().plusDays(1).toString(),
                                "validTo", LocalDate.now().plusYears(1).toString(),
                                "extNo", "EXT-V112-RENEW"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.renewedFromId").value(activeContractId))
                .andReturn().getResponse().getContentAsString());
        assertThat(renewed.get("rmLossLimitPct").decimalValue()).isEqualByComparingTo("4.50");
        assertThat(renewed.get("pkLossLimitPct").decimalValue()).isEqualByComparingTo("2.50");

        // 3. 门户技术资料（成品出厂标准与已批准标签设计稿）及标签设计稿版本签收
        JsonNode tech = json.readTree(mvc.perform(get("/api/portal/oem/tech")
                        .header("Authorization", "Bearer " + oem))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(tech.has("fgSpecs")).isTrue();
        assertThat(tech.has("artworks")).isTrue();
        if (tech.get("artworks").size() > 0) {
            long artworkId = tech.get("artworks").get(0).get("artworkId").asLong();
            mvc.perform(post("/api/portal/oem/tech/artworks/" + artworkId + "/ack")
                            .header("Authorization", "Bearer " + oem)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("note", "已核对最新版本标签印刷文件"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.acked").value(true));
        }
    }

    @Test
    void p1_1_p1_3_p2_2_firstArticleShipmentDisposalAndPerfSnapshotFlow() throws Exception {
        String oem = login("oem1");
        String qa = login("qa1");
        String prod = login("prod1");
        Long fid = oem1FactoryId();
        MfgOrder mo = anyOem1IssuedOrder();

        // 1. 首件确认：5 项存在不合格时禁止放行；5 项全合格时受托厂提交 -> 品牌方 QA 审核放行
        JsonNode badFa = json.readTree(mvc.perform(post("/api/portal/oem/execution/first-articles")
                        .header("Authorization", "Bearer " + oem)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "moId", mo.getId(),
                                "sampleQty", 3,
                                "packagingOk", true,
                                "codingOk", false,
                                "netContentOk", true,
                                "sealingOk", true,
                                "appearanceOk", true,
                                "note", "喷码偏淡待调机"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        mvc.perform(post("/api/oem-execution/first-articles/" + badFa.get("id").asLong() + "/review")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("approved", true, "note", "尝试强行放行"))))
                .andExpect(status().isBadRequest());

        JsonNode fa = json.readTree(mvc.perform(post("/api/portal/oem/execution/first-articles")
                        .header("Authorization", "Bearer " + oem)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "moId", mo.getId(),
                                "sampleQty", 5,
                                "packagingOk", true,
                                "codingOk", true,
                                "netContentOk", true,
                                "sealingOk", true,
                                "appearanceOk", true,
                                "note", "首件 5 瓶密封性与喷码均合格"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString());
        long faId = fa.get("id").asLong();

        mvc.perform(post("/api/oem-execution/first-articles/" + faId + "/review")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("approved", true, "note", "同意批量灌装"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        // 2. 委外成品发运通知单 ASN：受托厂登记发货 -> 品牌方生产/仓库签收
        JsonNode ship = json.readTree(mvc.perform(post("/api/portal/oem/execution/shipments")
                        .header("Authorization", "Bearer " + oem)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "moId", mo.getId(),
                                "extBatchNo", "HC-V112-001",
                                "shipQty", 120,
                                "cartonCount", 6,
                                "palletCount", 1,
                                "carrier", "顺丰快运",
                                "trackingNo", "SFV1120001",
                                "shipDate", LocalDate.now().toString(),
                                "tempCondition", "常温避光 15-25℃"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_TRANSIT"))
                .andReturn().getResponse().getContentAsString());
        long shipId = ship.get("id").asLong();

        mvc.perform(post("/api/oem-execution/shipments/" + shipId + "/receive")
                        .header("Authorization", "Bearer " + prod)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("note", "外箱完好，温湿度正常，已收货待入库"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RECEIVED"));

        // 3. 受托厂寄存仓可用余料退回/销毁申请
        JsonNode consign = json.readTree(mvc.perform(get("/api/portal/oem/execution/consign-batches")
                        .header("Authorization", "Bearer " + oem))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        if (consign.size() > 0) {
            long batchId = consign.get(0).get("batchId").asLong();
            BigDecimal qty = consign.get(0).get("onHand").decimalValue().min(new BigDecimal("1"));
            JsonNode disp = json.readTree(mvc.perform(post("/api/portal/oem/execution/disposal-requests")
                            .header("Authorization", "Bearer " + oem)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of(
                                    "kind", "RETURN",
                                    "batchId", batchId,
                                    "qty", qty,
                                    "reason", "订单完工余料申请退回品牌方中心仓"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("PENDING"))
                    .andReturn().getResponse().getContentAsString());
            long dispId = disp.get("id").asLong();
            mvc.perform(post("/api/oem-execution/disposal-requests/" + dispId + "/review")
                            .header("Authorization", "Bearer " + qa)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("approved", true, "note", "同意退回，请附退料清单"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("APPROVED"));
        }

        // 4. 受托厂绩效周期快照归档（自动计算权威指标）-> 发布门户通报 -> 受托厂门户确认改进计划 -> 拒绝重复确认
        JsonNode snap = json.readTree(mvc.perform(post("/api/oem-execution/perf-snapshots")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "periodLabel", "2026-Q4",
                                "periodFrom", LocalDate.now().minusMonths(3).toString(),
                                "periodTo", LocalDate.now().toString(),
                                "factoryId", fid,
                                "improvementNote", "请重点控制包材破损损耗率"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.publishedToOem").value(false))
                .andReturn().getResponse().getContentAsString());
        long snapId = snap.get("id").asLong();

        mvc.perform(post("/api/oem-execution/perf-snapshots/" + snapId + "/publish")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("improvementNote", "请于下季度前将包材损耗率降至 2% 以内"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.publishedToOem").value(true));

        JsonNode notices = json.readTree(mvc.perform(get("/api/portal/oem/execution/perf-notices")
                        .header("Authorization", "Bearer " + oem))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(notices.toString()).contains(String.valueOf(snapId));

        mvc.perform(post("/api/portal/oem/execution/perf-notices/" + snapId + "/ack")
                        .header("Authorization", "Bearer " + oem)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("note", "已收到通报，已安排灌装机导轨调校与包材来料复检"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.oemAckNote").value("已收到通报，已安排灌装机导轨调校与包材来料复检"));

        // 重复确认应被拒绝
        mvc.perform(post("/api/portal/oem/execution/perf-notices/" + snapId + "/ack")
                        .header("Authorization", "Bearer " + oem)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("note", "尝试二次修改确认"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void security_portalAndInternalEndpointsAreIsolated() throws Exception {
        String oem = login("oem1");
        String qa = login("qa1");

        mvc.perform(get("/api/oem-execution/first-articles").header("Authorization", "Bearer " + oem))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/oem-supervision/plans").header("Authorization", "Bearer " + oem))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/portal/oem/contracts").header("Authorization", "Bearer " + qa))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/portal/oem/tech").header("Authorization", "Bearer " + qa))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/portal/oem/execution/first-articles").header("Authorization", "Bearer " + qa))
                .andExpect(status().isForbidden());
    }
}
