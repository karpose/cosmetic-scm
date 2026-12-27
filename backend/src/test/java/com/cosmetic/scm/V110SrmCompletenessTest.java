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
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.PriceChangeStatus;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.purchase.PoPriceChangeRepository;
import com.cosmetic.scm.purchase.PurchaseOrder;
import com.cosmetic.scm.purchase.PurchaseOrderRepository;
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

/** V110 SRM 完整性增强（改价版本联动、取消单清改价、询价拦截过期必需证照、PR转RFQ与附件、门户拒单与档案、PO变更生产企业、供应商变更暂停新下单）集成测试。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-v110;MODE=MySQL;DB_CLOSE_DELAY=-1")
class V110SrmCompletenessTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ItemRepository items;
    @Autowired PartnerRepository partners;
    @Autowired PurchaseOrderRepository poRepo;
    @Autowired PoPriceChangeRepository priceChangeRepo;

    private String login(String u) throws Exception {
        String password = "admin".equals(u) ? "Admin@123456" : PWD;
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", u, "password", password))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("token").asText();
    }

    private Partner supHc() {
        return partners.findByCode("SUP-HC").orElseThrow();
    }

    private Item anyActiveRm() {
        return items.findAll().stream()
                .filter(i -> i.getItemType() == ItemType.RM && !i.isBanned() && i.isActive())
                .findFirst().orElseThrow();
    }

    @Test
    void p0_1_and_p0_2_priceChangeBumpsRevisionAndCancelPoRejectsPendingPriceChange() throws Exception {
        String purchase = login("purchase1");
        String sup = login("sup1");
        Partner hc = supHc();
        Item rm = anyActiveRm();

        // 0. 维护协议价 100 作为改价基准价
        mvc.perform(post("/api/supplier-prices")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "supplierId", hc.getId(),
                                "itemId", rm.getId(),
                                "unitPrice", 100,
                                "taxRate", 13,
                                "validFrom", LocalDate.now().minusDays(1).toString()))))
                .andExpect(status().isOk());

        // 1. 下单并由供应商确认交期
        JsonNode po = json.readTree(mvc.perform(post("/api/purchase-orders")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "supplierId", hc.getId(),
                                "expectedDate", LocalDate.now().plusDays(10).toString(),
                                "lines", List.of(Map.of("itemId", rm.getId(), "qty", 10, "unitPrice", 100, "taxRate", 13))))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        long poId = po.get("id").asLong();
        long lineId = po.get("lines").get(0).get("id").asLong();

        LocalDate promised = LocalDate.now().plusDays(8);
        mvc.perform(post("/api/portal/supplier/orders/" + poId + "/promise")
                        .header("Authorization", "Bearer " + sup)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("promisedDate", promised.toString(), "note", "确认接单"))))
                .andExpect(status().isOk());

        PurchaseOrder confirmed = poRepo.findById(poId).orElseThrow();
        assertThat(confirmed.getRevisionNo()).isEqualTo(1);
        assertThat(confirmed.getSupplierConfirmedAt()).isNotNull();
        assertThat(confirmed.getFirstPromisedDate()).isEqualTo(promised);

        // 2. P0-1：直接调低单价 -> 版本号加 1、清除确认时间、保留首次承诺交期
        mvc.perform(post("/api/purchase-orders/" + poId + "/prices")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "reason", "阶梯降价",
                                "lines", List.of(Map.of("poLineId", lineId, "unitPrice", 90, "taxRate", 13))))))
                .andExpect(status().isOk());

        PurchaseOrder revised = poRepo.findById(poId).orElseThrow();
        assertThat(revised.getRevisionNo()).isEqualTo(2);
        assertThat(revised.getSupplierConfirmedAt()).isNull();
        assertThat(revised.getFirstPromisedDate()).isEqualTo(promised);

        // 3. P0-2：抬价高于基准价触发 PENDING 改价申请，随后取消采购单 -> 改价申请自动退回
        mvc.perform(post("/api/purchase-orders/" + poId + "/prices")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "reason", "原料上涨试探",
                                "lines", List.of(Map.of("poLineId", lineId, "unitPrice", 150, "taxRate", 13))))))
                .andExpect(status().isOk());

        assertThat(priceChangeRepo.findByPoIdAndStatus(poId, PriceChangeStatus.PENDING)).hasSize(1);

        mvc.perform(post("/api/purchase-orders/" + poId + "/close")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("reason", "计划取消"))))
                .andExpect(status().isOk());

        assertThat(priceChangeRepo.findByPoIdAndStatus(poId, PriceChangeStatus.PENDING)).isEmpty();
        var rejected = priceChangeRepo.findByPoIdAndStatus(poId, PriceChangeStatus.REJECTED);
        assertThat(rejected).isNotEmpty();
        assertThat(rejected.get(0).getDecisionNote()).contains("采购单已取消");
    }

    @Test
    void p0_3_rfqRejectsSupplierWithExpiredRequiredLicense() throws Exception {
        String admin = login("admin");
        String qa = login("qa1");
        String purchase = login("purchase1");
        Item rm = anyActiveRm();

        // 创建独立合格供应商，避免影响其他测试
        JsonNode p = json.readTree(mvc.perform(post("/api/partners")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "code", "SUP-V110-EXP",
                                "name", "V110过期证照供应商",
                                "kind", PartnerKind.SUPPLIER.name(),
                                "licenseNo", "LIC-V110-OK",
                                "licenseExpiry", LocalDate.now().plusYears(1).toString()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long supId = p.get("id").asLong();

        // 审核合格进入名录
        mvc.perform(post("/api/qms/audits")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "partnerId", supId,
                                "auditDate", LocalDate.now().toString(),
                                "auditType", "INITIAL",
                                "score", 92,
                                "result", "PASS",
                                "auditor", "质量审核员",
                                "nextAuditDate", LocalDate.now().plusYears(1).toString(),
                                "password", PWD))))
                .andExpect(status().isOk());

        // 登记一张已过期且“下单必需”的证照
        mvc.perform(post("/api/supplier-files/licenses")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "supplierId", supId,
                                "licenseType", "TRADE",
                                "licenseNo", "TRADE-EXP-001",
                                "issuedOn", LocalDate.now().minusYears(2).toString(),
                                "expiresOn", LocalDate.now().minusDays(1).toString(),
                                "required", true))))
                .andExpect(status().isOk());

        // 发起询价邀请该供应商应被拦截
        mvc.perform(post("/api/rfqs")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", "V110证照拦截测试",
                                "deadline", LocalDate.now().plusDays(5).toString(),
                                "supplierIds", List.of(supId),
                                "lines", List.of(Map.of("itemId", rm.getId(), "qty", 5))))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void p1_1_prAttachmentsAndPrToRfqToAwardAutoLink() throws Exception {
        String prod = login("prod1");
        String sales = login("sales1");
        String purchase = login("purchase1");
        String admin = login("admin");
        String sup = login("sup1");
        Partner hc = supHc();
        Item rm = anyActiveRm();

        // 1. 提交采购申请并上传附件，验证销售不可访问附件
        JsonNode pr = json.readTree(mvc.perform(post("/api/purchase-requests")
                        .header("Authorization", "Bearer " + prod)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "neededBy", LocalDate.now().plusDays(15).toString(),
                                "reason", "V110测试备料",
                                "lines", List.of(Map.of("itemId", rm.getId(), "qty", 20))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long prId = pr.get("id").asLong();
        String prNo = pr.get("requestNo").asText();
        long prLineId = pr.get("lines").get(0).get("id").asLong();

        mvc.perform(MockMvcRequestBuilders.multipart("/api/attachments")
                        .file(new MockMultipartFile("file", "spec.pdf", "application/pdf", "%PDF-1.4 spec".getBytes()))
                        .param("ownerType", "PURCHASE_REQUEST")
                        .param("ownerId", String.valueOf(prId))
                        .header("Authorization", "Bearer " + prod))
                .andExpect(status().isOk());

        mvc.perform(get("/api/attachments")
                        .param("ownerType", "PURCHASE_REQUEST")
                        .param("ownerId", String.valueOf(prId))
                        .header("Authorization", "Bearer " + sales))
                .andExpect(status().isForbidden());

        // 2. 从待批准 PR 一键发起询价（自动批准 PR 并关联 rfq_request_link）
        JsonNode rfq = json.readTree(mvc.perform(post("/api/rfqs")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", "V110申请转询价",
                                "deadline", LocalDate.now().plusDays(5).toString(),
                                "supplierIds", List.of(hc.getId()),
                                "lines", List.of(Map.of(
                                        "itemId", rm.getId(),
                                        "qty", 20,
                                        "requestLineIds", List.of(prLineId)))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requestNos[0]").value(prNo))
                .andReturn().getResponse().getContentAsString());
        long rfqId = rfq.get("id").asLong();
        String rfqNo = rfq.get("rfqNo").asText();
        long rfqLineId = rfq.get("lines").get(0).get("id").asLong();

        // 验证 PR 列表可见关联的 rfqNo
        JsonNode prs = json.readTree(mvc.perform(get("/api/purchase-requests")
                        .header("Authorization", "Bearer " + purchase))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode matchedPr = null;
        for (JsonNode n : prs) {
            if (n.get("id").asLong() == prId) matchedPr = n;
        }
        assertThat(matchedPr).isNotNull();
        assertThat(matchedPr.get("status").asText()).isEqualTo("APPROVED");
        assertThat(matchedPr.get("rfqNos").toString()).contains(rfqNo);

        // 3. 供应商报价 -> 提前开标 -> 定标，自动生成 PO 并回填 PR 已下单进度
        mvc.perform(post("/api/portal/supplier/rfqs/" + rfqId + "/quote")
                        .header("Authorization", "Bearer " + sup)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "roundNo", 1,
                                "lines", List.of(Map.of(
                                        "rfqLineId", rfqLineId,
                                        "unitPrice", 88,
                                        "taxRate", 13,
                                        "leadDays", 5,
                                        "validUntil", LocalDate.now().plusDays(30).toString()))))))
                .andExpect(status().isOk());

        mvc.perform(post("/api/rfqs/" + rfqId + "/open")
                        .header("Authorization", "Bearer " + purchase))
                .andExpect(status().isOk());

        mvc.perform(post("/api/rfqs/" + rfqId + "/award")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "roundNo", 1,
                                "reason", "单家紧急寻源",
                                "password", "Admin@123456",
                                "lines", List.of(Map.of("rfqLineId", rfqLineId, "supplierId", hc.getId()))))))
                .andExpect(status().isOk());

        // 验证 PR 自动变为 ORDERED 且已下单数量等于 20
        JsonNode prsAfter = json.readTree(mvc.perform(get("/api/purchase-requests")
                        .header("Authorization", "Bearer " + purchase))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode matchedAfter = null;
        for (JsonNode n : prsAfter) {
            if (n.get("id").asLong() == prId) matchedAfter = n;
        }
        assertThat(matchedAfter).isNotNull();
        assertThat(matchedAfter.get("stage").asText()).isEqualTo("ORDERED");
        assertThat(new BigDecimal(matchedAfter.get("lines").get(0).get("ordered").asText()))
                .isEqualByComparingTo("20");
    }

    @Test
    void p1_2_supplierPortalRejectAndProfileLicensesContract() throws Exception {
        String purchase = login("purchase1");
        String sup = login("sup1");
        Partner hc = supHc();
        Item rm = anyActiveRm();

        // 1. 门户资料包含已登记证照列表与合同状态
        JsonNode profile = json.readTree(mvc.perform(get("/api/portal/supplier/profile")
                        .header("Authorization", "Bearer " + sup))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(profile.get("licenses").isArray()).isTrue();
        assertThat(profile.get("licenses").size()).isGreaterThanOrEqualTo(1);
        assertThat(profile.get("contractStatus").asText()).isNotBlank();

        // 2. 下单后供应商在门户拒单
        JsonNode po = json.readTree(mvc.perform(post("/api/purchase-orders")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "supplierId", hc.getId(),
                                "expectedDate", LocalDate.now().plusDays(10).toString(),
                                "lines", List.of(Map.of("itemId", rm.getId(), "qty", 12, "unitPrice", 50, "taxRate", 13))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long poId = po.get("id").asLong();
        String poNo = po.get("poNo").asText();

        mvc.perform(post("/api/portal/supplier/orders/" + poId + "/reject")
                        .header("Authorization", "Bearer " + sup)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("reason", "排产已满，交期无法满足"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rejectedAt").isNotEmpty())
                .andExpect(jsonPath("$.rejectReason").value("排产已满，交期无法满足"));

        // 3. 验证汇总、催货看板、待办均出现该拒单
        mvc.perform(get("/api/purchase-orders/summary").header("Authorization", "Bearer " + purchase))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rejectedPortalCount").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));

        JsonNode exp = json.readTree(mvc.perform(get("/api/purchase-orders/expedite")
                        .header("Authorization", "Bearer " + purchase))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(exp.toString()).contains(poNo).contains("REJECTED");

        JsonNode dash = json.readTree(mvc.perform(get("/api/dashboard")
                        .header("Authorization", "Bearer " + purchase))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(dash.toString()).contains("PO_SUPPLIER_REJECTED");

        // 4. 供应商重新确认交期后清除拒单标记
        mvc.perform(post("/api/portal/supplier/orders/" + poId + "/promise")
                        .header("Authorization", "Bearer " + sup)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "promisedDate", LocalDate.now().plusDays(14).toString(),
                                "note", "协商后同意延期交付"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rejectedAt").isEmpty());
    }

    @Test
    void p1_3_poChangeMakerNameUpdatesRevisionAndHistory() throws Exception {
        String purchase = login("purchase1");
        String sup = login("sup1");
        Partner hc = supHc();
        Item rm = anyActiveRm();

        JsonNode po = json.readTree(mvc.perform(post("/api/purchase-orders")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "supplierId", hc.getId(),
                                "expectedDate", LocalDate.now().plusDays(10).toString(),
                                "lines", List.of(Map.of(
                                        "itemId", rm.getId(),
                                        "qty", 10,
                                        "unitPrice", 60,
                                        "taxRate", 13,
                                        "makerName", "原生产厂A"))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long poId = po.get("id").asLong();
        long lineId = po.get("lines").get(0).get("id").asLong();

        mvc.perform(post("/api/portal/supplier/orders/" + poId + "/promise")
                        .header("Authorization", "Bearer " + sup)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("promisedDate", LocalDate.now().plusDays(10).toString()))))
                .andExpect(status().isOk());

        // 仅修改生产企业，不改数量
        mvc.perform(post("/api/purchase-orders/" + poId + "/changes")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "reason", "切换指定生产企业",
                                "lines", List.of(Map.of("poLineId", lineId, "qty", 10, "makerName", "新生产厂B"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(true))
                .andExpect(jsonPath("$.order.revisionNo").value(2));

        PurchaseOrder updated = poRepo.findById(poId).orElseThrow();
        assertThat(updated.getSupplierConfirmedAt()).isNull();

        JsonNode history = json.readTree(mvc.perform(get("/api/purchase-orders/" + poId + "/changes")
                        .header("Authorization", "Bearer " + purchase))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(history.get(0).get("lines").get(0).get("oldMakerName").asText()).isEqualTo("原生产厂A");
        assertThat(history.get(0).get("lines").get(0).get("makerName").asText()).isEqualTo("新生产厂B");
    }

    @Test
    void p1_4_supplierChangePauseOrderBlocksAndUnblocksNewPo() throws Exception {
        String admin = login("admin");
        String qa = login("qa1");
        String qso = login("qso1");
        String purchase = login("purchase1");
        Item rm = anyActiveRm();

        // 创建独立合格供应商用于暂停下单测试
        JsonNode p = json.readTree(mvc.perform(post("/api/partners")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "code", "SUP-V110-PAUSE",
                                "name", "V110变更暂停供应商",
                                "kind", PartnerKind.SUPPLIER.name(),
                                "licenseNo", "LIC-V110-P",
                                "licenseExpiry", LocalDate.now().plusYears(1).toString()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long supId = p.get("id").asLong();

        mvc.perform(post("/api/qms/audits")
                        .header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "partnerId", supId,
                                "auditDate", LocalDate.now().toString(),
                                "auditType", "INITIAL",
                                "score", 90,
                                "result", "PASS",
                                "auditor", "质量审核员",
                                "nextAuditDate", LocalDate.now().plusYears(1).toString(),
                                "password", PWD))))
                .andExpect(status().isOk());

        // 1. 登记条件变化并勾选“暂停新下单”
        JsonNode ch = json.readTree(mvc.perform(post("/api/supplier-files/changes")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "supplierId", supId,
                                "types", List.of("SITE"),
                                "source", "NOTICE",
                                "foundOn", LocalDate.now().toString(),
                                "description", "生产车间搬迁待核查",
                                "pauseOrder", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pauseOrder").value(true))
                .andReturn().getResponse().getContentAsString());
        long chId = ch.get("id").asLong();

        // 2. 新建采购单应被拦住
        mvc.perform(post("/api/purchase-orders")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "supplierId", supId,
                                "lines", List.of(Map.of("itemId", rm.getId(), "qty", 5, "unitPrice", 10, "taxRate", 13))))))
                .andExpect(status().isBadRequest());

        // 3. 质量评估为“不影响供货”后解除拦截，可正常下单
        mvc.perform(post("/api/supplier-files/changes/" + chId + "/assess")
                        .header("Authorization", "Bearer " + qso)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "result", "NO_IMPACT",
                                "opinion", "核查不影响核心工艺与洁净区",
                                "password", PWD))))
                .andExpect(status().isOk());

        mvc.perform(post("/api/purchase-orders")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "supplierId", supId,
                                "lines", List.of(Map.of("itemId", rm.getId(), "qty", 5, "unitPrice", 10, "taxRate", 13))))))
                .andExpect(status().isOk());
    }
}
