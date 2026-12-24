package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.AuditResult;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.security.UserRepository;
import com.cosmetic.scm.security.UserService;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 2026-12-24 供应商与采购评审查出的缺陷：名录、代确认对账、退供后付款、冻结判不合格、收货提醒、定标后改价。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-srm-gaps;MODE=MySQL;DB_CLOSE_DELAY=-1")
class SrmControlGapsTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static int seq;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired SupplierSteps suppliers;
    @Autowired PartnerRepository partners;
    @Autowired BatchRepository batches;
    @Autowired UserRepository users;
    @Autowired UserService userService;
    @Autowired TimeProvider time;
    @Autowired com.cosmetic.scm.purchase.PurchaseRuleRepository rules;

    private final Map<String, String> tokens = new HashMap<>();

    @BeforeEach
    void defaultRules() {
        com.cosmetic.scm.purchase.PurchaseRule r = rules.current();
        r.setConditionalQualifies(false);
        r.setRaiseFreeMode(com.cosmetic.scm.domain.RaiseFreeMode.NONE);
        r.setRaiseFreeValue(BigDecimal.ZERO);
        rules.save(r);
    }

    @BeforeEach
    void secondBuyerAndFinance() {
        if (!users.existsByUsername("purchase2")) {
            userService.newUser("purchase2", "采购二", PWD, EnumSet.of(Role.PURCHASE), null, false);
        }
    }

    private ResultActions send(String user, MockHttpServletRequestBuilder r, Object body) throws Exception {
        if (!tokens.containsKey(user)) {
            String pwd = "admin".equals(user) ? "Admin@123456" : PWD;
            tokens.put(user, json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("username", user, "password", pwd)))).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString()).get("token").asText());
        }
        r.header("Authorization", "Bearer " + tokens.get(user));
        return mvc.perform(body == null ? r : r.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private JsonNode ok(ResultActions r) throws Exception {
        return json.readTree(r.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static void refused(ResultActions r, String message) throws Exception {
        r.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString(message)));
    }

    private Map<String, Object> partner(String code) {
        return new HashMap<>(Map.of("code", code, "name", "供应商" + code, "kind", "SUPPLIER"));
    }

    private long supplier() throws Exception {
        return ok(send("admin", post("/api/partners"), partner("GAP-S" + ++seq))).get("id").asLong();
    }

    private long material() throws Exception {
        return ok(send("admin", post("/api/items"), item("GAP-M" + ++seq, false))).get("id").asLong();
    }

    private Map<String, Object> item(String code, boolean banned) {
        return Map.of("code", code, "name", "原料" + code, "itemType", "RM", "unit", "kg", "shelfMonths", 24, "banned", banned, "active", true);
    }

    private ResultActions order(long supplier, long item, String qty, String price) throws Exception {
        return send("purchase1", post("/api/purchase-orders"), Map.of("supplierId", supplier,
                "lines", List.of(Map.of("itemId", item, "qty", new BigDecimal(qty), "unitPrice", new BigDecimal(price), "taxRate", 13))));
    }

    private Batch receive(JsonNode po) throws Exception {
        long wh = 0;
        for (JsonNode w : ok(send("admin", get("/api/warehouses"), null))) {
            if ("WH-MAIN".equals(w.get("code").asText())) wh = w.get("id").asLong();
        }
        JsonNode line = po.get("lines").get(0);
        JsonNode r = ok(send("purchase1", post("/api/purchase-orders/" + po.get("id").asLong() + "/receipts"), Map.of("lines", List.of(Map.of(
                "poLineId", line.get("id").asLong(), "qty", line.get("qty").decimalValue(), "extBatchNo", "EXT-" + ++seq, "warehouseId", wh)))));
        return batches.findByBatchNo(r.get("batchNos").get(0).asText()).orElseThrow();
    }

    private ResultActions decide(Batch b, String decision) throws Exception {
        return send("qa1", post("/api/quality/batches/" + b.getId() + "/material-decision"),
                Map.of("decision", decision, "reportNo", "R-" + b.getId(), "note", "测试", "password", PWD));
    }

    private void freeze(Batch b) throws Exception {
        ok(send("qa1", post("/api/quality/freeze"), Map.of("batchNos", List.of(b.getBatchNo()), "reason", "投诉调查", "password", PWD)));
    }

    private void returnAll(Batch b, String qty) throws Exception {
        JsonNode stock = null;
        for (JsonNode c : ok(send("purchase1", get("/api/supplier-returns/candidates?supplierId=" + b.getPartnerId()), null))) {
            if (c.get("batchId").asLong() == b.getId()) stock = c;
        }
        long id = ok(send("purchase1", post("/api/supplier-returns"), Map.of("batchId", b.getId(), "warehouseId", stock.get("warehouseId").asLong(),
                "qty", new BigDecimal(qty), "reason", "不合格"))).get("id").asLong();
        ok(send("qa1", post("/api/supplier-returns/" + id + "/approve"), Map.of("password", PWD)));
    }

    /** 登记到已审批的对账单。 */
    private long approvedStatement(long supplier) throws Exception {
        JsonNode st = ok(send("purchase1", post("/api/statements"), Map.of("supplierId", supplier, "periodTo", time.today().toString())));
        long id = st.get("id").asLong();
        assertThat(st.get("offlineConfirmAllowed").asBoolean()).isTrue();
        ok(send("purchase1", post("/api/statements/" + id + "/offline-confirm"),
                Map.of("confirmedOn", time.today().toString(), "reference", "回签单-" + id, "password", PWD)));
        ok(send("purchase1", post("/api/statements/" + id + "/invoice"), Map.of("invoiceNo", "INV-GAP-" + id, "invoiceDate", time.today().toString(),
                "amount", st.get("totalAmount").decimalValue())));
        ok(send("finance1", post("/api/statements/" + id + "/approve"), Map.of("password", PWD, "invoiceReviewVersion", 0)));
        return id;
    }

    private Map<String, Object> pay(String amount) {
        return Map.of("payDate", time.today().toString(), "amount", new BigDecimal(amount));
    }

    @Test
    void theApprovedSupplierListOnlyFollowsQualityAudits() throws Exception {
        LocalDate today = time.today();
        Map<String, Object> req = partner("GAP-LIST");
        req.put("qualified", true);
        JsonNode created = ok(send("admin", post("/api/partners"), req));
        long s = created.get("id").asLong();
        long m = material();
        // 新建时勾了也不算，要先审核
        assertThat(created.get("qualified").asBoolean()).isFalse();
        refused(order(s, m, "1", "10"), "不在合格供应商名录");
        refused(send("admin", put("/api/partners/" + s), req), "供应商审核");

        // 只有“有条件合格”不能列入
        suppliers.audit(s, today.minusDays(400), AuditResult.CONDITIONAL);
        assertThat(partners.findById(s).orElseThrow().isQualified()).isFalse();
        suppliers.audit(s, today.minusDays(100), AuditResult.PASS);
        ok(order(s, m, "1", "10"));

        suppliers.audit(s, today.minusDays(1), AuditResult.FAIL);
        refused(order(s, m, "1", "10"), "不在合格供应商名录");
        refused(send("admin", put("/api/partners/" + s), req), "供应商审核");
        // 补录以前的合格审核，不盖掉后来的不合格
        suppliers.audit(s, today.minusDays(300), AuditResult.PASS);
        assertThat(partners.findById(s).orElseThrow().isQualified()).isFalse();
        assertThat(ok(send("qa1", get("/api/audit?q=供应商GAP-LIST"), null)).toString()).contains("合格名录不变");

        // 其他资料照样能改；导入的旧模板带“合格名录”列，和现在不一致时按行报错
        req.remove("qualified");
        req.put("contact", "李经理");
        assertThat(ok(send("admin", put("/api/partners/" + s), req)).get("qualified").asBoolean()).isFalse();
        req.put("qualified", true);
        JsonNode dry = ok(send("admin", post("/api/import/partners"), Map.of("rows", List.of(req), "dryRun", true)));
        assertThat(dry.get("errors").toString()).contains("供应商审核");

        // 改类别绕不过审核
        suppliers.audit(s, today, AuditResult.PASS);
        req.put("kind", "CUSTOMER");
        ok(send("admin", put("/api/partners/" + s), req));
        req.put("kind", "SUPPLIER");
        assertThat(ok(send("admin", put("/api/partners/" + s), req)).get("qualified").asBoolean()).isFalse();
    }

    @Test
    void statementsOfSuppliersWithoutAPortalAccountAreConfirmedOnASignedCopy() throws Exception {
        long s = suppliers.qualify(supplier());
        Batch b = receive(ok(order(s, material(), "10", "11.30")));
        ok(decide(b, "RELEASED"));
        JsonNode st = ok(send("purchase1", post("/api/statements"), Map.of("supplierId", s, "periodTo", time.today().toString())));
        String url = "/api/statements/" + st.get("id").asLong();
        Map<String, Object> confirm = new HashMap<>(Map.of("confirmedOn", time.today().toString(), "reference", "邮件回签 0612", "password", "wrong"));
        refused(send("purchase1", post(url + "/offline-confirm"), confirm), "密码");
        confirm.put("password", PWD);
        send("finance1", post(url + "/offline-confirm"), confirm).andExpect(status().isForbidden());
        confirm.put("confirmedOn", time.today().plusDays(1).toString());
        refused(send("purchase1", post(url + "/offline-confirm"), confirm), "不能晚于今天");
        confirm.put("confirmedOn", time.today().toString());

        // 有启用的门户账号就要对方自己确认
        userService.newUser("gap_portal", "门户", PWD, EnumSet.of(Role.SUPPLIER_PORTAL), s, false);
        refused(send("purchase1", post(url + "/offline-confirm"), confirm), "门户确认");
        assertThat(ok(send("purchase1", get("/api/statements?statementNo=" + st.get("statementNo").asText()), null)).get(0)
                .get("offlineConfirmAllowed").asBoolean()).isFalse();
        var portal = users.findByUsername("gap_portal").orElseThrow();
        portal.setEnabled(false);
        users.save(portal);

        JsonNode done = ok(send("purchase1", post(url + "/offline-confirm"), confirm));
        assertThat(done.get("status").asText()).isEqualTo("CONFIRMED");
        assertThat(done.get("confirmReference").asText()).isEqualTo("邮件回签 0612");
        refused(send("purchase1", post(url + "/offline-confirm"), confirm), "不能确认");
    }

    @Test
    void aFullyReturnedBatchNoLongerBlocksPaymentAndApprovalCanBeWithdrawn() throws Exception {
        long s = suppliers.qualify(supplier());
        Batch good = receive(ok(order(s, material(), "10", "10")));
        Batch bad = receive(ok(order(s, material(), "10", "20")));
        ok(decide(good, "RELEASED"));
        ok(decide(bad, "RELEASED"));
        long st = approvedStatement(s);

        freeze(bad);
        refused(send("finance1", post("/api/statements/" + st + "/pay"), pay("300")), "撤回审批");
        refused(send("purchase1", post("/api/statements/" + st + "/cancel"), Map.of("reason", "重做")), "撤回审批");
        // 只退了一部分，剩下的还没有结论
        returnAll(bad, "4");
        refused(send("finance1", post("/api/statements/" + st + "/pay"), pay("300")), bad.getBatchNo());
        returnAll(bad, "6");
        assertThat(ok(send("finance1", post("/api/statements/" + st + "/pay"), pay("100"))).get("status").asText()).isEqualTo("APPROVED");
        // 付过款就不能撤回
        refused(send("finance1", post("/api/statements/" + st + "/withdraw-approval"), Map.of("reason", "改单", "password", PWD)), "已有收付款记录");
        assertThat(ok(send("finance1", post("/api/statements/" + st + "/pay"), pay("200"))).get("status").asText()).isEqualTo("PAID");
        // 退回去的货在下一张对账单冲减
        JsonNode next = ok(send("purchase1", get("/api/statements/preview?supplierId=" + s + "&periodTo=" + time.today()), null));
        assertThat(next.toString()).contains("-200");
    }

    @Test
    void withdrawnApprovalLetsTheStatementBeVoidedAndRebilled() throws Exception {
        long s = suppliers.qualify(supplier());
        Batch good = receive(ok(order(s, material(), "10", "10")));
        Batch bad = receive(ok(order(s, material(), "10", "20")));
        ok(decide(good, "RELEASED"));
        ok(decide(bad, "RELEASED"));
        long st = approvedStatement(s);
        String url = "/api/statements/" + st;
        Map<String, Object> withdraw = Map.of("reason", "其中一批要退", "password", PWD);
        send("purchase1", post(url + "/withdraw-approval"), withdraw).andExpect(status().isForbidden());
        ok(send("finance1", post(url + "/finance-sync"), Map.of("syncStatus", "SYNCED", "extVoucherNo", "V-1")));
        refused(send("finance1", post(url + "/withdraw-approval"), withdraw), "已制证");
        ok(send("finance1", post(url + "/finance-sync"), Map.of("syncStatus", "PENDING")));
        JsonNode back = ok(send("finance1", post(url + "/withdraw-approval"), withdraw));
        assertThat(back.get("status").asText()).isEqualTo("INVOICED");
        assertThat(back.get("approvedBy").isNull()).isTrue();
        freeze(bad);
        ok(send("purchase1", post(url + "/cancel"), Map.of("reason", "重做")));
        returnAll(bad, "10");
        // 只结算合格的那一批，退掉的不冲减
        JsonNode redo = ok(send("purchase1", post("/api/statements"), Map.of("supplierId", s, "periodTo", time.today().toString())));
        assertThat(redo.get("totalAmount").decimalValue()).isEqualByComparingTo("100");
    }

    @Test
    void frozenMaterialCanBeRejectedDirectly() throws Exception {
        long s = suppliers.qualify(supplier());
        Batch b = receive(ok(order(s, material(), "10", "10")));
        ok(decide(b, "RELEASED"));
        refused(decide(b, "REJECTED"), "不是待检");
        freeze(b);
        refused(decide(b, "RELEASED"), "解冻");
        ok(decide(b, "REJECTED"));
        assertThat(batches.findById(b.getId()).orElseThrow().getStatus()).isEqualTo(BatchStatus.REJECTED);
        assertThat(ok(send("qa1", get("/api/audit?q=" + b.getBatchNo()), null)).toString()).contains("冻结物料判不合格");
    }

    @Test
    void receivingWarnsAndBannedMaterialCannotBeReleased() throws Exception {
        long s = suppliers.qualify(supplier());
        String code = "GAP-BAN" + ++seq;
        long m = ok(send("admin", post("/api/items"), item(code, false))).get("id").asLong();
        long entry = ok(send("purchase1", post("/api/approved-materials/suppliers/" + s), Map.of("itemId", m, "makerName", "甲厂", "qualityReq", "符合内控标准", "basis", "审核合格"))).get("id").asLong();
        ok(send("qso1", post("/api/approved-materials/approve"), Map.of("entries", List.of(Map.of("supplierId", s, "id", entry)), "password", PWD)));
        JsonNode po = ok(order(s, m, "10", "10"));
        String warnings = "/api/purchase-orders/" + po.get("id").asLong() + "/receipt-warnings";
        assertThat(ok(send("purchase1", get(warnings), null))).isEmpty();
        suppliers.audit(s, time.today(), AuditResult.FAIL);
        ok(send("admin", put("/api/items/" + m), item(code, true)));
        assertThat(ok(send("purchase1", get(warnings), null)).toString()).contains("不在合格供应商名录").contains("禁用原料");
        // 货到了照常收进待检，审计写明提醒
        Batch b = receive(po);
        assertThat(b.getStatus()).isEqualTo(BatchStatus.QUARANTINE);
        assertThat(ok(send("qa1", get("/api/audit?q=" + po.get("poNo").asText()), null)).toString()).contains("收货时提醒");
        refused(decide(b, "RELEASED"), "禁用原料");
        ok(decide(b, "REJECTED"));
    }

    @Test
    void raisingAnAwardedOrContractPriceNeedsASecondPerson() throws Exception {
        long s = suppliers.qualify(supplier());
        long m = material();
        userService.newUser("gap_rfq", "报价", PWD, EnumSet.of(Role.SUPPLIER_PORTAL), s, false);
        JsonNode rfq = ok(send("purchase1", post("/api/rfqs"), Map.of("title", "定标改价", "deadline", time.today().toString(),
                "lines", List.of(Map.of("itemId", m, "qty", 10)), "supplierIds", List.of(s))));
        long rfqId = rfq.get("id").asLong();
        long rfqLine = rfq.get("lines").get(0).get("id").asLong();
        ok(send("gap_rfq", post("/api/portal/supplier/rfqs/" + rfqId + "/quote"), Map.of("lines", List.of(Map.of("rfqLineId", rfqLine,
                "unitPrice", 40, "taxRate", 13, "leadDays", 7, "validUntil", time.today().plusDays(30).toString())))));
        ok(send("purchase1", post("/api/rfqs/" + rfqId + "/open"), Map.of()));
        ok(send("purchase2", post("/api/rfqs/" + rfqId + "/award"), award(rfqLine, s)));
        JsonNode po = null;
        for (JsonNode x : ok(send("purchase1", get("/api/purchase-orders"), null))) {
            if (x.get("supplierId").asLong() == s) po = x;
        }
        long poId = po.get("id").asLong();

        // 降价只要写原因；高于定标价要签批，单价先不变
        assertThat(setPrice(po, "39").get("change").isNull()).isTrue();
        JsonNode change = setPrice(po, "400").get("change");
        assertThat(change.get("lines").get(0).get("referencePrice").decimalValue()).isEqualByComparingTo("40");
        assertThat(change.get("lines").get(0).get("referenceLabel").asText()).isEqualTo("定标价");
        assertThat(priceOf(poId)).isEqualByComparingTo("39");
        refused(send("purchase1", post("/api/purchase-orders/" + poId + "/prices"), prices(po, "41")), "待签批的改价申请");
        assertThat(ok(send("finance1", get("/api/dashboard"), null)).toString()).contains("采购改价待签批").doesNotContain("400");

        String url = "/api/purchase-orders/price-changes/" + change.get("id").asLong() + "/decide";
        Map<String, Object> yes = Map.of("approve", true, "password", PWD);
        refused(send("purchase1", post(url), yes), "不能是申请人");
        send("qa1", post(url), yes).andExpect(status().isForbidden());
        send("qa1", get("/api/purchase-orders/price-changes"), null).andExpect(status().isForbidden());
        refused(send("purchase2", post(url), Map.of("approve", false, "password", PWD)), "退回时请写明原因");
        ok(send("purchase2", post(url), Map.of("approve", false, "note", "没有依据", "password", PWD)));
        assertThat(priceOf(poId)).isEqualByComparingTo("39");
        refused(send("purchase2", post(url), yes), "不能重复签批");

        JsonNode second = setPrice(po, "45").get("change");
        ok(send("finance1", post("/api/purchase-orders/price-changes/" + second.get("id").asLong() + "/decide"), yes));
        assertThat(priceOf(poId)).isEqualByComparingTo("45");
        assertThat(ok(send("purchase1", get("/api/purchase-orders/price-changes"), null)).toString()).doesNotContain(po.get("poNo").asText());
        // 从签批过的价往下改不用再签批
        assertThat(setPrice(po, "44").get("change").isNull()).isTrue();

        // 没有定标的看下单日的协议价
        long m2 = material();
        ok(send("purchase1", post("/api/supplier-prices"), Map.of("supplierId", s, "itemId", m2, "unitPrice", 5, "taxRate", 13,
                "validFrom", time.today().toString())));
        JsonNode po2 = ok(order(s, m2, "10", "5"));
        assertThat(setPrice(po2, "6").get("change").get("lines").get(0).get("referenceLabel").asText()).isEqualTo("协议价");
    }

    /** 质量安全负责人改成“有条件合格可以下单”，名录马上按新规则重算；改回去的移出名录。 */
    @Test
    void theQsoDecidesWhetherConditionalAuditsAllowOrders() throws Exception {
        LocalDate today = time.today();
        long m = material();
        long onlyConditional = supplier();
        suppliers.audit(onlyConditional, today.minusDays(5), AuditResult.CONDITIONAL);
        long passedBefore = suppliers.qualify(supplier());
        suppliers.audit(passedBefore, today, AuditResult.CONDITIONAL);
        long failedLast = supplier();
        suppliers.audit(failedLast, today.minusDays(5), AuditResult.CONDITIONAL);
        suppliers.audit(failedLast, today, AuditResult.FAIL);
        refused(order(onlyConditional, m, "1", "10"), "不在合格供应商名录");

        String url = "/api/purchase-rules/conditional";
        Map<String, Object> on = Map.of("qualifies", true, "reason", "先小批量试用", "password", PWD);
        send("admin", post(url), on).andExpect(status().isForbidden());
        send("qa1", post(url), on).andExpect(status().isForbidden());
        refused(send("qso1", post(url), Map.of("qualifies", true, "reason", "试用", "password", "wrong")), "密码");
        refused(send("qso1", post(url), Map.of("qualifies", true, "password", PWD)), "修改原因");
        JsonNode preview = ok(send("qa1", get("/api/purchase-rules/conditional-affected?qualifies=true"), null));
        assertThat(preview.findValuesAsText("partnerId")).contains(String.valueOf(onlyConditional))
                .doesNotContain(String.valueOf(passedBefore), String.valueOf(failedLast));
        assertThat(partners.findById(onlyConditional).orElseThrow().isQualified()).isFalse();

        assertThat(ok(send("qso1", post(url), on))).isEqualTo(preview);
        ok(order(onlyConditional, m, "1", "10"));
        refused(order(failedLast, m, "1", "10"), "不在合格供应商名录");
        refused(send("qso1", post(url), on), "没有变化");
        // 打开以后登记的有条件合格直接列入，不合格以后再有条件合格的也恢复
        long later = supplier();
        suppliers.audit(later, today, AuditResult.CONDITIONAL);
        assertThat(partners.findById(later).orElseThrow().isQualified()).isTrue();
        suppliers.audit(failedLast, today, AuditResult.CONDITIONAL);
        assertThat(partners.findById(failedLast).orElseThrow().isQualified()).isTrue();

        ok(send("qso1", post(url), Map.of("qualifies", false, "reason", "试用结束", "password", PWD)));
        for (long id : new long[] {onlyConditional, later, failedLast}) {
            assertThat(partners.findById(id).orElseThrow().isQualified()).isFalse();
        }
        assertThat(partners.findById(passedBefore).orElseThrow().isQualified()).isTrue();
        JsonNode history = ok(send("purchase1", get("/api/purchase-rules"), null)).get("conditionalChanges");
        assertThat(history.get(0).get("before").asText()).isEqualTo("可以下单");
        assertThat(history.get(0).get("after").asText()).isEqualTo("不能下单");
        assertThat(history.get(0).get("reason").asText()).isEqualTo("试用结束");
        assertThat(ok(send("qa1", get("/api/audit?q=有条件合格能否下单"), null)).toString()).contains("可以下单 → 不能下单", "试用结束");
        assertThat(ok(send("qa1", get("/api/audit?q=" + partners.findById(later).orElseThrow().getCode()), null)).toString()).contains("移出合格名录并停止下单");
        send("sales1", get("/api/purchase-rules"), null).andExpect(status().isForbidden());
    }

    /** 财务设免签额度：按整张单累计，分几次抬也算在一起；质量部看不到额度。 */
    @Test
    void smallRaisesWithinTheFreeLimitTakeEffectWithoutASecondPerson() throws Exception {
        String url = "/api/purchase-rules/raise-free";
        Map<String, Object> amount = Map.of("mode", "AMOUNT", "value", 7654.32, "reason", "零星涨价", "password", PWD);
        send("purchase1", post(url), amount).andExpect(status().isForbidden());
        send("qso1", post(url), amount).andExpect(status().isForbidden());
        refused(send("finance1", post(url), Map.of("mode", "AMOUNT", "value", 0, "reason", "零星涨价", "password", PWD)), "大于 0");
        refused(send("finance1", post(url), Map.of("mode", "PCT", "value", 101, "reason", "零星涨价", "password", PWD)), "不能超过 100%");
        assertThat(ok(send("finance1", post(url), amount)).get("raiseFreeText").asText()).contains("7654.32 元");
        JsonNode forQa = ok(send("qa1", get("/api/purchase-rules"), null));
        assertThat(forQa.get("raiseFreeMode").isNull()).isTrue();
        assertThat(forQa.toString()).doesNotContain("7654");
        assertThat(ok(send("qa1", get("/api/audit?q=采购改价免签额度"), null)).toString()).doesNotContain("7654");
        ok(send("admin", post(url), Map.of("mode", "AMOUNT", "value", 10, "reason", "改小", "password", "Admin@123456")));

        long s = suppliers.qualify(supplier());
        long m = material();
        ok(send("purchase1", post("/api/supplier-prices"), Map.of("supplierId", s, "itemId", m, "unitPrice", 5, "taxRate", 13,
                "validFrom", time.today().toString())));
        // 10 件：每件多 0.6 合计 6 元免签；再多 0.5 累计 11 元要签批
        JsonNode po = ok(order(s, m, "10", "5"));
        long poId = po.get("id").asLong();
        assertThat(setPrice(po, "5.6").get("change").isNull()).isTrue();
        assertThat(priceOf(poId)).isEqualByComparingTo("5.6");
        assertThat(ok(send("admin", get("/api/audit?q=" + po.get("poNo").asText()), null)).toString()).contains("在免签额度内");
        assertThat(setPrice(po, "6.1").get("change").isNull()).isFalse();
        assertThat(priceOf(poId)).isEqualByComparingTo("5.6");

        ok(send("finance1", post(url), Map.of("mode", "PCT", "value", 2, "reason", "按比例", "password", PWD)));
        JsonNode po2 = ok(order(s, m, "10", "5"));
        assertThat(setPrice(po2, "5.1").get("change").isNull()).isTrue();
        assertThat(setPrice(po2, "5.11").get("change").isNull()).isFalse();
    }

    private static Map<String, Object> award(long line, long supplier) {
        return Map.of("reason", "价格合适", "password", PWD, "lines", List.of(Map.of("rfqLineId", line, "supplierId", supplier)));
    }

    private Map<String, Object> prices(JsonNode po, String price) {
        return Map.of("reason", "供应商调价", "lines", List.of(Map.of("poLineId", po.get("lines").get(0).get("id").asLong(),
                "unitPrice", new BigDecimal(price), "taxRate", 13)));
    }

    private JsonNode setPrice(JsonNode po, String price) throws Exception {
        return ok(send("purchase1", post("/api/purchase-orders/" + po.get("id").asLong() + "/prices"), prices(po, price)));
    }

    private BigDecimal priceOf(long poId) throws Exception {
        return ok(send("purchase1", get("/api/purchase-orders/" + poId), null)).get("lines").get(0).get("unitPrice").decimalValue();
    }
}
