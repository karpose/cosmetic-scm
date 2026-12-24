package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.audit.AuditRepository;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.purchase.PurchaseOrderRepository;
import com.cosmetic.scm.purchase.PurchaseRule;
import com.cosmetic.scm.purchase.PurchaseRuleRepository;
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

/** 采购单审批（按金额分档、高于协议价）、变更留版本、打印稿。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-po-approval;MODE=MySQL;DB_CLOSE_DELAY=-1")
class PoApprovalTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static int seq;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired SupplierSteps suppliers;
    @Autowired UserRepository users;
    @Autowired UserService userService;
    @Autowired TimeProvider time;
    @Autowired PurchaseRuleRepository rules;
    @Autowired PurchaseOrderRepository orders;
    @Autowired AuditRepository audits;

    private final Map<String, String> tokens = new HashMap<>();

    @BeforeEach
    void setUp() {
        limits(null, null);
        if (!users.existsByUsername("purchase2")) {
            userService.newUser("purchase2", "采购二", PWD, EnumSet.of(Role.PURCHASE), null, false);
        }
    }

    private void limits(String from, String senior) {
        PurchaseRule r = rules.current();
        r.setApproveFrom(from == null ? null : new BigDecimal(from));
        r.setSeniorFrom(senior == null ? null : new BigDecimal(senior));
        rules.save(r);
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

    private JsonNode read(String user, String path) throws Exception {
        return ok(send(user, get(path), null));
    }

    private static void refused(ResultActions r, String message) throws Exception {
        r.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString(message)));
    }

    private long supplier() throws Exception {
        String code = "POA-S" + ++seq;
        return suppliers.qualify(ok(send("admin", post("/api/partners"), Map.of("code", code, "name", "供应商" + code, "kind", "SUPPLIER"))).get("id").asLong());
    }

    private String portal(long supplier) {
        String name = "poa_sup" + supplier;
        userService.newUser(name, "门户", PWD, EnumSet.of(Role.SUPPLIER_PORTAL), supplier, false);
        return name;
    }

    private long material() throws Exception {
        String code = "POA-M" + ++seq;
        return ok(send("admin", post("/api/items"), Map.of("code", code, "name", "原料" + code, "itemType", "RM", "unit", "kg",
                "shelfMonths", 24, "banned", false, "active", true))).get("id").asLong();
    }

    private static Map<String, Object> line(long item, String qty, String price) {
        Map<String, Object> m = new HashMap<>(Map.of("itemId", item, "qty", new BigDecimal(qty)));
        if (price != null) {
            m.put("unitPrice", new BigDecimal(price));
            m.put("taxRate", 13);
        }
        return m;
    }

    @SafeVarargs
    private final JsonNode order(long supplier, Map<String, Object>... lines) throws Exception {
        return ok(send("purchase1", post("/api/purchase-orders"), Map.of("supplierId", supplier, "lines", List.of(lines))));
    }

    private ResultActions approve(String user, long po, boolean yes, String note) throws Exception {
        return decide(user, "/api/purchase-orders/" + po + "/approval", yes, note);
    }

    private ResultActions decide(String user, String path, boolean yes, String note) throws Exception {
        return send(user, post(path), Map.of("approve", yes, "note", note, "password", PWD));
    }

    private ResultActions change(String user, long po, List<Object> lines, List<Object> added) throws Exception {
        return send(user, post("/api/purchase-orders/" + po + "/changes"), Map.of("lines", lines, "added", added, "reason", "需求变了"));
    }

    private static Map<String, Object> qty(JsonNode po, int index, String qty) {
        return Map.of("poLineId", po.get("lines").get(index).get("id").asLong(), "qty", new BigDecimal(qty));
    }

    private ResultActions receive(JsonNode po, String qty) throws Exception {
        long wh = 0;
        for (JsonNode w : read("admin", "/api/warehouses")) {
            if ("WH-MAIN".equals(w.get("code").asText())) wh = w.get("id").asLong();
        }
        return send("purchase1", post("/api/purchase-orders/" + po.get("id").asLong() + "/receipts"), Map.of("lines", List.of(Map.of(
                "poLineId", po.get("lines").get(0).get("id").asLong(), "qty", new BigDecimal(qty), "extBatchNo", "EXT-" + ++seq, "warehouseId", wh))));
    }

    private static List<Object> none() {
        return List.of();
    }

    @Test
    void financeSetsTheLimitsAndOthersCannotSeeThem() throws Exception {
        Map<String, Object> req = Map.of("approveFrom", 1000, "seniorFrom", 5000, "reason", "内控要求", "password", PWD);
        send("purchase1", post("/api/purchase-rules/po-approval"), req).andExpect(status().isForbidden());
        refused(send("finance1", post("/api/purchase-rules/po-approval"), Map.of("approveFrom", 1000, "seniorFrom", 500, "reason", "写反了", "password", PWD)), "不能低于");
        JsonNode v = ok(send("finance1", post("/api/purchase-rules/po-approval"), req));
        assertThat(v.get("approvalText").asText()).isEqualTo("1000 元起要审批，5000 元起由财务或管理员审批");
        assertThat(v.get("approvalChanges").get(0).get("before").asText()).isEqualTo("不按金额审批");
        refused(send("finance1", post("/api/purchase-rules/po-approval"), req), "没有变化");
        assertThat(read("qa1", "/api/purchase-rules").get("approvalText").isNull()).isTrue();
        ok(send("finance1", post("/api/purchase-rules/po-approval"), Map.of("reason", "先停用", "password", PWD)));
        assertThat(rules.current().getApproveFrom()).isNull();
    }

    @Test
    void largeOrderWaitsForAnotherPerson() throws Exception {
        limits("1000", "5000");
        long s = supplier();
        String sup = portal(s);
        long m = material();
        assertThat(order(s, line(m, "9", "100")).get("approvalStatus").asText()).isEqualTo("NONE");
        JsonNode po = order(s, line(m, "10", "100"));
        long id = po.get("id").asLong();
        assertThat(po.get("approvalStatus").asText()).isEqualTo("PENDING");
        // 批准前不能收货、打印，供应商看不到
        refused(receive(po, "1"), "还没审批");
        refused(send("purchase1", get("/api/purchase-orders/" + id + "/print"), null), "还没审批");
        assertThat(read(sup, "/api/portal/supplier/orders").toString()).doesNotContain(po.get("poNo").asText());
        send(sup, post("/api/portal/supplier/orders/" + id + "/promise"), Map.of("promisedDate", time.today().plusDays(5).toString())).andExpect(status().isNotFound());
        assertThat(read("admin", "/api/dashboard").toString()).contains("PO_APPROVAL", po.get("poNo").asText());
        // 下单人不能批自己的
        refused(approve("purchase1", id, true, ""), "不能是下单人");
        send("qa1", post("/api/purchase-orders/" + id + "/approval"), Map.of("approve", true, "password", PWD)).andExpect(status().isForbidden());
        assertThat(ok(approve("purchase2", id, true, "")).get("approvedBy").asText()).isEqualTo("purchase2");
        refused(approve("purchase2", id, true, ""), "已审批");
        assertThat(read(sup, "/api/portal/supplier/orders").toString()).contains(po.get("poNo").asText());
        ok(receive(po, "10"));

        // 高一档要财务或管理员
        long big = order(s, line(m, "50", "100")).get("id").asLong();
        refused(approve("purchase2", big, true, ""), "由财务或管理员审批");
        ok(approve("finance1", big, true, ""));

        // 退回就作废
        long back = order(s, line(m, "20", "100")).get("id").asLong();
        refused(approve("purchase2", back, false, ""), "写明原因");
        JsonNode rejected = ok(approve("purchase2", back, false, "数量太多"));
        assertThat(rejected.get("status").asText()).isEqualTo("CANCELLED");
        assertThat(rejected.get("closeReason").asText()).isEqualTo("审批退回：数量太多");
        assertThat(read(sup, "/api/portal/supplier/orders").toString()).doesNotContain(rejected.get("poNo").asText());
    }

    @Test
    void unpricedOrderIsApprovedOnlyAfterPricing() throws Exception {
        limits("1000", null);
        JsonNode po = order(supplier(), line(material(), "10", null));
        long id = po.get("id").asLong();
        assertThat(po.get("approvalReason").asText()).contains("没填单价");
        refused(approve("purchase2", id, true, ""), "补齐单价");
        JsonNode priced = ok(send("purchase2", post("/api/purchase-orders/" + id + "/prices"), Map.of("lines",
                List.of(Map.of("poLineId", po.get("lines").get(0).get("id").asLong(), "unitPrice", 5, "taxRate", 13)))));
        assertThat(priced.get("change").isNull()).isTrue();
        // 填单价的人也不能批
        refused(approve("purchase2", id, true, ""), "改过这张单的人");
        ok(approve("finance1", id, true, ""));
    }

    @Test
    void orderAboveContractPriceNeedsApprovalWithoutAnyLimit() throws Exception {
        long s = supplier();
        long m = material();
        ok(send("purchase1", post("/api/supplier-prices"), Map.of("supplierId", s, "itemId", m, "unitPrice", 5, "taxRate", 13,
                "validFrom", time.today().minusDays(1).toString())));
        assertThat(order(s, line(m, "1", null)).get("approvalStatus").asText()).isEqualTo("NONE");
        assertThat(order(s, line(m, "1", "4")).get("approvalStatus").asText()).isEqualTo("NONE");
        JsonNode po = order(s, line(m, "1", "50"));
        assertThat(po.get("approvalStatus").asText()).isEqualTo("PENDING");
        assertThat(po.get("approvalReason").asText()).contains("高于定标价或协议价").doesNotContain("50");
    }

    @Test
    void changeMakesNewVersionAndSupplierConfirmsAgain() throws Exception {
        long s = supplier();
        String sup = portal(s);
        long m = material();
        long m2 = material();
        JsonNode po = order(s, line(m, "10", "3"));
        long id = po.get("id").asLong();
        LocalDate first = time.today().plusDays(5);
        ok(send(sup, post("/api/portal/supplier/orders/" + id + "/promise"), Map.of("promisedDate", first.toString())));
        refused(change("purchase1", id, none(), none()), "没有变化");
        refused(change("purchase1", id, none(), List.of(line(m, "1", "3"))), "直接改那一行");
        send("qa1", post("/api/purchase-orders/" + id + "/changes"), Map.of("reason", "x")).andExpect(status().isForbidden());

        JsonNode r = ok(change("purchase1", id, List.of(qty(po, 0, "20")), List.of(line(m2, "5", "7"))));
        assertThat(r.get("applied").asBoolean()).isTrue();
        assertThat(r.get("order").get("revisionNo").asInt()).isEqualTo(2);
        assertThat(r.get("order").get("lines").size()).isEqualTo(2);
        assertThat(r.get("order").get("supplierConfirmedAt").isNull()).isTrue();
        JsonNode mine = read(sup, "/api/portal/supplier/orders").get(0);
        assertThat(mine.get("revisions").get(0).asText()).contains("第 2 版", "10 改为 20 kg", "加 ").doesNotContain("需求变了");
        // 重新确认时推迟交期，第一次承诺的不变
        ok(send(sup, post("/api/portal/supplier/orders/" + id + "/promise"), Map.of("promisedDate", first.plusDays(9).toString())));
        assertThat(orders.findById(id).orElseThrow().getFirstPromisedDate()).isEqualTo(first);

        // 单价不给仓库看，变更记录可以看
        String history = read("qa1", "/api/purchase-orders/" + id + "/changes").toString();
        assertThat(history).contains("需求变了").contains("\"unitPrice\":null");
        assertThat(read("purchase1", "/api/purchase-orders/" + id + "/changes").toString()).contains("\"unitPrice\":7");
        JsonNode print = read("finance1", "/api/purchase-orders/" + id + "/print");
        assertThat(print.get("totalAmount").decimalValue()).isEqualByComparingTo("95");
        assertThat(print.get("revisionNo").asInt()).isEqualTo(2);
        send("qa1", get("/api/purchase-orders/" + id + "/print"), null).andExpect(status().isForbidden());
    }

    @Test
    void quantityCannotGoBelowReceivedAndNotified() throws Exception {
        long s = supplier();
        String sup = portal(s);
        JsonNode po = order(s, line(material(), "10", "3"), line(material(), "4", "3"));
        long id = po.get("id").asLong();
        ok(receive(po, "3"));
        ok(send(sup, post("/api/portal/supplier/orders/" + id + "/promise"), Map.of("promisedDate", time.today().plusDays(5).toString())));
        long notice = ok(send(sup, post("/api/portal/supplier/orders/" + id + "/shipments"), Map.of("shipDate", time.today().toString(), "lines",
                List.of(Map.of("poLineId", po.get("lines").get(0).get("id").asLong(), "qty", 2, "extBatchNo", "N1", "mfgDate", time.today().toString())))))
                .get("shipments").get(0).get("id").asLong();
        refused(change("purchase1", id, List.of(qty(po, 0, "4")), none()), "不能少于合计 5");
        ok(send(sup, post("/api/portal/supplier/shipments/" + notice + "/cancel"), null));
        // 余量都不要了，单子就收齐了
        JsonNode done = ok(change("purchase1", id, List.of(qty(po, 0, "3"), qty(po, 1, "0")), none())).get("order");
        assertThat(done.get("status").asText()).isEqualTo("RECEIVED");
        assertThat(read("purchase1", "/api/purchase-orders/" + id + "/print").get("lines").size()).isEqualTo(1);
        refused(change("purchase1", id, List.of(qty(po, 0, "9")), none()), "不能变更");

        JsonNode fresh = order(s, line(material(), "4", "3"));
        refused(change("purchase1", fresh.get("id").asLong(), List.of(qty(fresh, 0, "0")), none()), "取消采购单");
    }

    @Test
    void increaseAboveTheLimitWaitsAndOldContentStaysInForce() throws Exception {
        limits("1000", "5000");
        JsonNode po = order(supplier(), line(material(), "5", "100"));
        long id = po.get("id").asLong();
        assertThat(ok(change("purchase1", id, List.of(qty(po, 0, "9")), none())).get("applied").asBoolean()).isTrue();
        JsonNode r = ok(change("purchase1", id, List.of(qty(po, 0, "60")), none()));
        assertThat(r.get("applied").asBoolean()).isFalse();
        assertThat(r.get("order").get("changePending").asBoolean()).isTrue();
        assertThat(r.get("order").get("lines").get(0).get("qty").decimalValue()).isEqualByComparingTo("9");
        refused(change("purchase1", id, List.of(qty(po, 0, "8")), none()), "待审批的变更");
        refused(send("purchase1", post("/api/purchase-orders/" + id + "/prices"), Map.of("reason", "x", "lines",
                List.of(Map.of("poLineId", po.get("lines").get(0).get("id").asLong(), "unitPrice", 90, "taxRate", 13)))), "待审批的变更");
        JsonNode pending = null;
        for (JsonNode p : read("finance1", "/api/purchase-orders/pending-changes")) {
            if (p.get("change").get("poId").asLong() == id) pending = p;
        }
        assertThat(pending.get("afterAmount").decimalValue()).isEqualByComparingTo("6000");
        assertThat(pending.get("seniorOnly").asBoolean()).isTrue();
        // 等审批时照原来的数量收货
        ok(receive(po, "2"));
        String path = "/api/purchase-orders/changes/" + pending.get("change").get("id").asLong() + "/decide";
        refused(decide("purchase1", path, true, ""), "不能是申请人");
        refused(decide("purchase2", path, true, ""), "由财务或管理员审批");
        JsonNode done = ok(decide("finance1", path, true, ""));
        assertThat(done.get("lines").get(0).get("remaining").decimalValue()).isEqualByComparingTo("58");
        assertThat(done.get("revisionNo").asInt()).isEqualTo(3);
        refused(decide("finance1", path, true, ""), "不能重复审批");
        // 减少的不用审批
        assertThat(ok(change("purchase1", id, List.of(qty(po, 0, "55")), none())).get("applied").asBoolean()).isTrue();
        // 关闭采购单时待审批的变更一起退回
        assertThat(ok(change("purchase1", id, List.of(qty(po, 0, "70")), none())).get("applied").asBoolean()).isFalse();
        ok(send("purchase1", post("/api/purchase-orders/" + id + "/close"), Map.of("reason", "不要了")));
        assertThat(read("purchase1", "/api/purchase-orders/" + id + "/changes").get(0).get("status").asText()).isEqualTo("REJECTED");
        // 审计文字不带金额
        assertThat(audits.findAll().stream().filter(a -> po.get("poNo").asText().equals(a.getTarget()) && a.getAction().contains("采购单变更")))
                .isNotEmpty().noneMatch(a -> String.valueOf(a.getDetail()).contains("6000"));
    }

    @Test
    void priceChangeThatCrossesTheLimitNeedsSignOff() throws Exception {
        limits("1000", null);
        JsonNode po = order(supplier(), line(material(), "10", "50"));
        long id = po.get("id").asLong();
        long l = po.get("lines").get(0).get("id").asLong();
        assertThat(ok(send("purchase1", post("/api/purchase-orders/" + id + "/prices"), Map.of("reason", "涨价", "lines",
                List.of(Map.of("poLineId", l, "unitPrice", 60, "taxRate", 13))))).get("change").isNull()).isTrue();
        JsonNode change = ok(send("purchase1", post("/api/purchase-orders/" + id + "/prices"), Map.of("reason", "涨价", "lines",
                List.of(Map.of("poLineId", l, "unitPrice", 200, "taxRate", 13))))).get("change");
        assertThat(change.isNull()).isFalse();
        JsonNode done = ok(decide("purchase2", "/api/purchase-orders/price-changes/" + change.get("id").asLong() + "/decide", true, ""));
        assertThat(done.get("lines").get(0).get("unitPrice").decimalValue()).isEqualByComparingTo("200");
        assertThat(done.get("revisionNo").asInt()).isEqualTo(3);
    }
}
