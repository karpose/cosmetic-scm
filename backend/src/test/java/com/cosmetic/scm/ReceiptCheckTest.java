package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.audit.AuditRepository;
import com.cosmetic.scm.dashboard.DashboardService;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.purchase.PurchaseRule;
import com.cosmetic.scm.purchase.PurchaseRuleRepository;
import com.cosmetic.scm.purchase.ReceiptCheckRepository;
import com.cosmetic.scm.quality.QualityDecision;
import com.cosmetic.scm.quality.QualityDecisionRepository;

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

/** 来料验收（收货时登记、补登、更正、检验放行核对）和允许超收的比例。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-receipt-check;MODE=MySQL;DB_CLOSE_DELAY=-1")
class ReceiptCheckTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static int seq;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired SupplierSteps suppliers;
    @Autowired PurchaseRuleRepository rules;
    @Autowired ReceiptCheckRepository checks;
    @Autowired QualityDecisionRepository decisions;
    @Autowired BatchRepository batches;
    @Autowired AuditRepository audits;
    @Autowired DashboardService dashboard;

    private final Map<String, String> tokens = new HashMap<>();

    @BeforeEach
    void setUp() {
        PurchaseRule r = rules.current();
        r.setRequireReceiptCheck(false);
        r.setOverReceiptRmPct(BigDecimal.ZERO);
        r.setOverReceiptPkPct(BigDecimal.ZERO);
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

    private record Po(long id, String no, long line) {
    }

    private Po order(String type, String qty) throws Exception {
        String code = "RCK-" + ++seq;
        long supplier = suppliers.qualify(ok(send("admin", post("/api/partners"), Map.of("code", code + "S", "name", "供应商" + code, "kind", "SUPPLIER"))).get("id").asLong());
        long item = ok(send("admin", post("/api/items"), Map.of("code", code, "name", "物料" + code, "itemType", type, "unit", "kg",
                "shelfMonths", 24, "banned", false, "active", true))).get("id").asLong();
        JsonNode po = ok(send("purchase1", post("/api/purchase-orders"), Map.of("supplierId", supplier,
                "lines", List.of(Map.of("itemId", item, "qty", new BigDecimal(qty))))));
        return new Po(po.get("id").asLong(), po.get("poNo").asText(), po.get("lines").get(0).get("id").asLong());
    }

    private static Map<String, Object> check(String label, String importResult, String note) {
        Map<String, Object> results = new HashMap<>(Map.of("DOCS", "OK", "LABEL", label, "CERT", "OK", "PACKAGE", "OK"));
        if (importResult != null) {
            results.put("IMPORT", importResult);
        }
        Map<String, Object> m = new HashMap<>(Map.of("deliveryNo", "SH-1", "results", results));
        if (note != null) {
            m.put("issueNote", note);
        }
        return m;
    }

    private ResultActions receive(Po po, String qty, Map<String, Object> check) throws Exception {
        long wh = 0;
        for (JsonNode w : read("purchase1", "/api/warehouses")) {
            if ("WH-MAIN".equals(w.get("code").asText())) {
                wh = w.get("id").asLong();
            }
        }
        Map<String, Object> line = new HashMap<>(Map.of("poLineId", po.line(), "qty", new BigDecimal(qty), "extBatchNo", "LOT-" + ++seq, "warehouseId", wh));
        if (check != null) {
            line.put("check", check);
        }
        return send("purchase1", post("/api/purchase-orders/" + po.id() + "/receipts"), Map.of("lines", List.of(line)));
    }

    private long received(Po po, String qty, Map<String, Object> check) throws Exception {
        String no = ok(receive(po, qty, check)).get("batchNos").get(0).asText();
        return batches.findByBatchNo(no).orElseThrow().getId();
    }

    private ResultActions register(String user, long batch, Map<String, Object> check, String reason) throws Exception {
        Map<String, Object> m = new HashMap<>(check);
        m.put("reason", reason);
        return send(user, post("/api/receipt-checks/batches/" + batch), m);
    }

    private ResultActions decide(long batch, String decision, String receiptNote) throws Exception {
        Map<String, Object> m = new HashMap<>(Map.of("decision", decision, "reportNo", "QC-1", "note", "检验完成", "password", PWD));
        m.put("receiptNote", receiptNote);
        return send("qa1", post("/api/quality/batches/" + batch + "/material-decision"), m);
    }

    private QualityDecision decision(long batch) {
        return decisions.findByBatchIdOrderByIdDesc(batch).get(0);
    }

    private JsonNode detail(long batch) throws Exception {
        return read("viewer1", "/api/receipt-checks/batches/" + batch);
    }

    private boolean todo(String kind, String text) {
        return dashboard.summary().todos().stream().anyMatch(t -> t.kind().equals(kind) && t.toString().contains(text));
    }

    @Test
    void theCheckIsSavedWithTheReceiptAndKeptOnRelease() throws Exception {
        Po po = order("RM", "10");
        refused(receive(po, "10", check("OK", null, null)), "还没选“进口检验检疫证明”");
        assertThat(read("purchase1", "/api/purchase-orders/" + po.id()).get("lines").get(0).get("receivedQty").decimalValue()).isEqualByComparingTo("0");
        long batch = received(po, "10", check("OK", "NA", null));
        assertThat(detail(batch).at("/row/status").asText()).isEqualTo("OK");
        assertThat(detail(batch).at("/row/check/deliveryNo").asText()).isEqualTo("SH-1");
        ok(decide(batch, "RELEASED", null));
        assertThat(decision(batch).getReceiptStatus()).isEqualTo("OK");
        // 放行后不能再改
        refused(register("qa1", batch, check("OK", "NA", null), "想改"), "只有待检的批次");
    }

    @Test
    void anIssueNeedsAHandlingNoteToRelease() throws Exception {
        Po po = order("RM", "10");
        refused(receive(po, "10", check("ISSUE", "NA", null)), "写明具体情况");
        long batch = received(po, "10", check("ISSUE", "NA", "标签批号和报告不一致"));
        String no = batches.findById(batch).orElseThrow().getBatchNo();
        assertThat(todo("RECEIPT_ISSUE", no)).isTrue();
        refused(decide(batch, "RELEASED", " "), "写明怎么处理的");
        ok(decide(batch, "RELEASED", "供应商补发了更正后的报告"));
        assertThat(decision(batch).getReceiptStatus()).isEqualTo("ISSUE");
        assertThat(decision(batch).getReceiptNote()).isEqualTo("供应商补发了更正后的报告");
        assertThat(todo("RECEIPT_ISSUE", no)).isFalse();

        // 判不合格不用写，也不记验收情况
        long bad = received(order("RM", "10"), "10", check("ISSUE", "NA", "外包装破损"));
        ok(decide(bad, "REJECTED", null));
        assertThat(decision(bad).getReceiptStatus()).isNull();
    }

    @Test
    void aMissingCheckOnlyRemindsUntilTheRuleIsTurnedOn() throws Exception {
        Po po = order("PK", "20");
        long first = received(po, "10", null);
        assertThat(todo("RECEIPT_CHECK", po.no())).isTrue();
        ok(decide(first, "RELEASED", null));
        assertThat(decision(first).getReceiptStatus()).isEqualTo("MISSING");

        long second = received(po, "10", null);
        Map<String, Object> on = Map.of("required", true, "reason", "质量部要求", "password", PWD);
        send("purchase1", post("/api/purchase-rules/receipt-check"), on).andExpect(status().isForbidden());
        ok(send("qso1", post("/api/purchase-rules/receipt-check"), on));
        refused(decide(second, "RELEASED", null), "没有来料验收记录，不能放行");
        // 包材没有进口检验检疫这一项
        ok(register("purchase1", second, check("OK", null, null), null));
        assertThat(todo("RECEIPT_CHECK", po.no())).isFalse();
        ok(decide(second, "RELEASED", null));
    }

    @Test
    void aCorrectionKeepsTheOldRecordAndNeedsAReason() throws Exception {
        long batch = received(order("PK", "10"), "10", check("OK", null, null));
        send("sales1", post("/api/receipt-checks/batches/" + batch), check("OK", null, null)).andExpect(status().isForbidden());
        refused(register("qa1", batch, check("ISSUE", null, "少一箱标签"), " "), "更正要写原因");
        JsonNode after = ok(register("qa1", batch, check("ISSUE", null, "少一箱标签"), "收货时看漏了"));
        assertThat(after.at("/row/status").asText()).isEqualTo("ISSUE");
        assertThat(after.get("history")).hasSize(1);
        assertThat(after.at("/history/0/voidReason").asText()).isEqualTo("收货时看漏了");
        assertThat(checks.findByBatchIdOrderByIdDesc(batch)).hasSize(2);
        String no = batches.findById(batch).orElseThrow().getBatchNo();
        assertThat(audits.findAll()).anyMatch(a -> "更正来料验收".equals(a.getAction()) && no.equals(a.getTarget())
                && a.getDetail().contains("都符合 → 物料标签不符（少一箱标签）"));
    }

    @Test
    void overReceiptFollowsThePercentageOfTheMaterialType() throws Exception {
        Po pk = order("PK", "1000");
        refused(receive(pk, "1001", null), "超过未收数量 1000");
        Map<String, Object> pct = Map.of("rmPct", 0, "pkPct", 3, "reason", "印刷包材按批量交货", "password", PWD);
        send("purchase1", post("/api/purchase-rules/over-receipt"), pct).andExpect(status().isForbidden());
        assertThat(ok(send("finance1", post("/api/purchase-rules/over-receipt"), pct)).get("overReceiptText").asText()).isEqualTo("原料不能超收，包材最多超收 3%");

        received(pk, "990", null);
        assertThat(read("purchase1", "/api/purchase-orders/" + pk.id() + "/receipt-limits").get(0).get("max").decimalValue()).isEqualByComparingTo("40");
        refused(receive(pk, "40.0001", null), "允许超收 3%，最多能收 40");
        received(pk, "40", null);
        JsonNode done = read("purchase1", "/api/purchase-orders/" + pk.id());
        assertThat(done.get("status").asText()).isEqualTo("RECEIVED");
        assertThat(done.get("lines").get(0).get("receivedQty").decimalValue()).isEqualByComparingTo("1030");
        assertThat(audits.findAll()).anyMatch(a -> "采购收货".equals(a.getAction()) && pk.no().equals(a.getTarget()) && a.getDetail().contains("超收 30"));

        // 原料的比例没改，照旧不能超收
        refused(receive(order("RM", "10"), "10.1", null), "超过未收数量 10");
    }

    @Test
    void theReportListsBatchesWithoutARecordToo() throws Exception {
        received(order("PK", "10"), "10", null);
        send("viewer1", get("/api/reports/receipt-checks"), null).andExpect(status().isOk());
    }
}
