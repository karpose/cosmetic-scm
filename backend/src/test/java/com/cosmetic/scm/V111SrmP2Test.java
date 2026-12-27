package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.notify.NotifyService;
import com.cosmetic.scm.purchase.PurchaseOrder;
import com.cosmetic.scm.purchase.PurchaseOrderRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.UserRepository;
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

/** V111 SRM P2 完整性增强（询价单附件与门户只读下载、PO变更期望到货日、供应商每日提醒补齐、起订量与订货倍数强制校验规则）集成测试。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:scm-v111;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.mail.host=smtp.test.local"
})
class V111SrmP2Test {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ItemRepository items;
    @Autowired PartnerRepository partners;
    @Autowired PurchaseOrderRepository poRepo;
    @Autowired UserRepository userRepo;
    @Autowired com.cosmetic.scm.security.UserService userService;
    @Autowired NotifyService notifyService;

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

    private int supplierNotifyCount(String email) {
        return notifyService.status().suppliers().stream()
                .filter(p -> email.equalsIgnoreCase(p.email()))
                .mapToInt(NotifyService.PersonView::itemCount)
                .findFirst().orElse(0);
    }

    @Test
    void p2_1_rfqAttachmentsAndSupplierPortalReadOnlyIsolation() throws Exception {
        String purchase = login("purchase1");
        String sup1 = login("sup1");
        Partner hc = supHc();
        Partner otherSup = partners.findAll().stream()
                .filter(p -> p.getKind() == com.cosmetic.scm.domain.PartnerKind.SUPPLIER && !p.getId().equals(hc.getId()))
                .findFirst().orElseThrow();
        if (userRepo.findByUsername("sup_v111_other").isEmpty()) {
            userService.newUser("sup_v111_other", "其他供应商测试", PWD,
                    java.util.EnumSet.of(com.cosmetic.scm.domain.Role.SUPPLIER_PORTAL), otherSup.getId(), false);
        }
        String sup2 = login("sup_v111_other");
        Item rm = anyActiveRm();

        // 1. 仅邀请 SUP-HC（sup1）发起询价
        JsonNode rfq = json.readTree(mvc.perform(post("/api/rfqs")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", "V111询价资料附件测试",
                                "deadline", LocalDate.now().plusDays(5).toString(),
                                "supplierIds", List.of(hc.getId()),
                                "lines", List.of(Map.of("itemId", rm.getId(), "qty", 10))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long rfqId = rfq.get("id").asLong();

        // 2. 采购上传询价单规格书 PDF 附件
        byte[] pdfBytes = "%PDF-1.4 rfq-spec-v111".getBytes();
        JsonNode att = json.readTree(mvc.perform(MockMvcRequestBuilders.multipart("/api/attachments")
                        .file(new MockMultipartFile("file", "rfq-spec.pdf", "application/pdf", pdfBytes))
                        .param("ownerType", "RFQ")
                        .param("ownerId", String.valueOf(rfqId))
                        .param("note", "包装与指标要求")
                        .header("Authorization", "Bearer " + purchase))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long attId = att.get("id").asLong();

        // 3. 受邀供应商 sup1 可只读查看和下载
        mvc.perform(get("/api/portal/supplier/rfqs/" + rfqId + "/attachments")
                        .header("Authorization", "Bearer " + sup1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(attId))
                .andExpect(jsonPath("$[0].fileName").value("rfq-spec.pdf"));

        byte[] downloaded = mvc.perform(get("/api/portal/supplier/attachments/" + attId + "/download")
                        .header("Authorization", "Bearer " + sup1))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(downloaded).isEqualTo(pdfBytes);

        // 4. 未受邀供应商 sup2 严格隔离，列表和下载均返回 404
        mvc.perform(get("/api/portal/supplier/rfqs/" + rfqId + "/attachments")
                        .header("Authorization", "Bearer " + sup2))
                .andExpect(status().isNotFound());

        mvc.perform(get("/api/portal/supplier/attachments/" + attId + "/download")
                        .header("Authorization", "Bearer " + sup2))
                .andExpect(status().isNotFound());
    }

    @Test
    void p2_2_poChangeExpectedDateUpdatesRevisionAndPortalNotice() throws Exception {
        String purchase = login("purchase1");
        String sup1 = login("sup1");
        Partner hc = supHc();
        Item rm = anyActiveRm();

        LocalDate origExpected = LocalDate.now().plusDays(10);
        LocalDate promised = LocalDate.now().plusDays(8);
        LocalDate newExpected = LocalDate.now().plusDays(16);

        JsonNode po = json.readTree(mvc.perform(post("/api/purchase-orders")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "supplierId", hc.getId(),
                                "expectedDate", origExpected.toString(),
                                "lines", List.of(Map.of("itemId", rm.getId(), "qty", 10, "unitPrice", 50, "taxRate", 13))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long poId = po.get("id").asLong();

        mvc.perform(post("/api/portal/supplier/orders/" + poId + "/promise")
                        .header("Authorization", "Bearer " + sup1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("promisedDate", promised.toString(), "note", "首次确认"))))
                .andExpect(status().isOk());

        // 期望到货日不能早于今天
        mvc.perform(post("/api/purchase-orders/" + poId + "/changes")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "lines", List.of(),
                                "expectedDate", LocalDate.now().minusDays(1).toString(),
                                "reason", "测试过去日期"))))
                .andExpect(status().isBadRequest());

        // 仅修改期望到货日 -> 生效、升版、清除供应商确认、保留首次承诺交期
        mvc.perform(post("/api/purchase-orders/" + poId + "/changes")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "lines", List.of(),
                                "expectedDate", newExpected.toString(),
                                "reason", "产线排期顺延"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(true))
                .andExpect(jsonPath("$.order.revisionNo").value(2))
                .andExpect(jsonPath("$.order.expectedDate").value(newExpected.toString()));

        PurchaseOrder updated = poRepo.findById(poId).orElseThrow();
        assertThat(updated.getSupplierConfirmedAt()).isNull();
        assertThat(updated.getFirstPromisedDate()).isEqualTo(promised);

        // 变更历史记录改前改后期望到货日
        mvc.perform(get("/api/purchase-orders/" + poId + "/changes")
                        .header("Authorization", "Bearer " + purchase))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].oldExpectedDate").value(origExpected.toString()))
                .andExpect(jsonPath("$[0].newExpectedDate").value(newExpected.toString()));

        // 供应商门户展示期望到货日变更说明
        JsonNode portalOrders = json.readTree(mvc.perform(get("/api/portal/supplier/orders")
                        .header("Authorization", "Bearer " + sup1))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode matched = null;
        for (JsonNode n : portalOrders) {
            if (n.get("id").asLong() == poId) matched = n;
        }
        assertThat(matched).isNotNull();
        assertThat(matched.get("revisions").toString()).contains("期望到货日").contains(newExpected.toString());
    }

    @Test
    void p2_3_supplierDailyReminderIncludesFileLicensesAndSkipsRejectedPo() throws Exception {
        String purchase = login("purchase1");
        String sup1 = login("sup1");
        Partner hc = supHc();
        Item rm = anyActiveRm();

        AppUser supUser = userRepo.findByUsername("sup1").orElseThrow();
        String email = "sup1-v111@test.local";
        supUser.setEmail(email);
        userRepo.save(supUser);

        int baseCount = supplierNotifyCount(email);

        // 1. 新增一张 15 天后到期的供应商档案证照 -> 每日提醒数量 +1
        mvc.perform(post("/api/supplier-files/licenses")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "supplierId", hc.getId(),
                                "licenseType", "CERTIFICATE",
                                "licenseNo", "CERT-V111-SOON",
                                "issuedOn", LocalDate.now().minusYears(1).toString(),
                                "expiresOn", LocalDate.now().plusDays(15).toString(),
                                "required", false))))
                .andExpect(status().isOk());

        int afterLicense = supplierNotifyCount(email);
        assertThat(afterLicense).isEqualTo(baseCount + 1);

        // 2. 下单 -> 待确认采购单进提醒 (+1)
        JsonNode po = json.readTree(mvc.perform(post("/api/purchase-orders")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "supplierId", hc.getId(),
                                "expectedDate", LocalDate.now().plusDays(12).toString(),
                                "lines", List.of(Map.of("itemId", rm.getId(), "qty", 8, "unitPrice", 40, "taxRate", 13))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long poId = po.get("id").asLong();

        int afterPo = supplierNotifyCount(email);
        assertThat(afterPo).isEqualTo(afterLicense + 1);

        // 3. 供应商拒单后不再重复发送 SUP_CONFIRM 待确认提醒 (-1)
        mvc.perform(post("/api/portal/supplier/orders/" + poId + "/reject")
                        .header("Authorization", "Bearer " + sup1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("reason", "排产冲突"))))
                .andExpect(status().isOk());

        assertThat(supplierNotifyCount(email)).isEqualTo(afterLicense);
    }

    @Test
    void p2_4_purchaseRuleEnforceSupplyTermBlocksOrderAndPoChange() throws Exception {
        String admin = login("admin");
        String purchase = login("purchase1");
        Partner hc = supHc();
        Item rm = anyActiveRm();

        // 1. 登记供货条件：起订量 50，订货倍数 10
        mvc.perform(put("/api/supply-terms/" + hc.getId() + "/" + rm.getId())
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "minOrderQty", 50,
                                "orderMultiple", 10,
                                "leadDays", 5))))
                .andExpect(status().isOk());

        // 2. 默认关闭（只提醒）：低于起订量也能下单
        mvc.perform(get("/api/purchase-rules").header("Authorization", "Bearer " + purchase))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enforceSupplyTerm").value(false));

        mvc.perform(post("/api/purchase-orders")
                        .header("Authorization", "Bearer " + purchase)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "supplierId", hc.getId(),
                                "lines", List.of(Map.of("itemId", rm.getId(), "qty", 25, "unitPrice", 20, "taxRate", 13))))))
                .andExpect(status().isOk());

        // 3. 管理员签批开启强制校验
        mvc.perform(post("/api/purchase-rules/supply-term")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "enforce", true,
                                "reason", "严格按包材/原料整件起订量下单",
                                "password", "Admin@123456"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enforceSupplyTerm").value(true));

        try {
            // 低于起订量被拦住
            mvc.perform(post("/api/purchase-orders")
                            .header("Authorization", "Bearer " + purchase)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of(
                                    "supplierId", hc.getId(),
                                    "lines", List.of(Map.of("itemId", rm.getId(), "qty", 25, "unitPrice", 20, "taxRate", 13))))))
                    .andExpect(status().isBadRequest());

            // 不是订货倍数被拦住
            mvc.perform(post("/api/purchase-orders")
                            .header("Authorization", "Bearer " + purchase)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of(
                                    "supplierId", hc.getId(),
                                    "lines", List.of(Map.of("itemId", rm.getId(), "qty", 55, "unitPrice", 20, "taxRate", 13))))))
                    .andExpect(status().isBadRequest());

            // 满足起订量且为订货倍数 -> 下单成功
            JsonNode po = json.readTree(mvc.perform(post("/api/purchase-orders")
                            .header("Authorization", "Bearer " + purchase)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of(
                                    "supplierId", hc.getId(),
                                    "lines", List.of(Map.of("itemId", rm.getId(), "qty", 60, "unitPrice", 20, "taxRate", 13))))))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            long poId = po.get("id").asLong();
            long lineId = po.get("lines").get(0).get("id").asLong();

            // 采购单加量不合倍数 -> 被拦住
            mvc.perform(post("/api/purchase-orders/" + poId + "/changes")
                            .header("Authorization", "Bearer " + purchase)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of(
                                    "reason", "补加非整件数量",
                                    "lines", List.of(Map.of("poLineId", lineId, "qty", 65))))))
                    .andExpect(status().isBadRequest());

            // 加量符合倍数 -> 成功
            mvc.perform(post("/api/purchase-orders/" + poId + "/changes")
                            .header("Authorization", "Bearer " + purchase)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of(
                                    "reason", "整件加量",
                                    "lines", List.of(Map.of("poLineId", lineId, "qty", 70))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.applied").value(true));
        } finally {
            // 恢复默认关闭，不影响其他测试
            mvc.perform(post("/api/purchase-rules/supply-term")
                            .header("Authorization", "Bearer " + admin)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of(
                                    "enforce", false,
                                    "reason", "测试结束恢复默认",
                                    "password", "Admin@123456"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.enforceSupplyTerm").value(false));
        }
    }
}
