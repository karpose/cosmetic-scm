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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import com.cosmetic.scm.dashboard.DashboardService;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.InventoryService;
import com.cosmetic.scm.keymaterial.RawSample;
import com.cosmetic.scm.keymaterial.RawSampleRepository;
import com.cosmetic.scm.purchase.PurchaseRule;
import com.cosmetic.scm.purchase.PurchaseRuleRepository;
import com.cosmetic.scm.quality.QualityDecision;
import com.cosmetic.scm.quality.QualityDecisionRepository;
import com.cosmetic.scm.support.BusinessTime;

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

/** 关键原料目录（登记、签批、替换、移出）和留样（扣库存、检验放行核对、领用、销毁、作废、有效期更正）。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-key-material;MODE=MySQL;DB_CLOSE_DELAY=-1")
class KeyMaterialTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static int seq;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired SupplierSteps suppliers;
    @Autowired PurchaseRuleRepository rules;
    @Autowired RawSampleRepository samples;
    @Autowired QualityDecisionRepository decisions;
    @Autowired BatchRepository batches;
    @Autowired InventoryService inventory;
    @Autowired DashboardService dashboard;

    private final Map<String, String> tokens = new HashMap<>();

    @BeforeEach
    void setUp() {
        PurchaseRule r = rules.current();
        r.setRequireRawSample(false);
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

    private JsonNode read(String path) throws Exception {
        return ok(send("viewer1", get(path), null));
    }

    private static void refused(ResultActions r, String message) throws Exception {
        r.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString(message)));
    }

    // ---------- 步骤 ----------

    private long item(String type) throws Exception {
        String code = "KEY-" + ++seq;
        return ok(send("admin", post("/api/items"), Map.of("code", code, "name", "物料" + code, "itemType", type, "unit", "kg",
                "shelfMonths", 24, "banned", false, "active", true))).get("id").asLong();
    }

    private static Map<String, Object> entry(String min, int keep) {
        return Map.of("reason", "主要功效原料", "spec", "纯度不低于 99%", "storageReq", "密封避光", "minQty", new BigDecimal(min),
                "qtyBasis", "全项检验用量的 2 倍", "keepMonths", keep);
    }

    private long pending(String user, long item, String min, int keep) throws Exception {
        return ok(send(user, post("/api/key-materials/items/" + item), entry(min, keep))).get("id").asLong();
    }

    private ResultActions approve(long item, long id) throws Exception {
        return send("qso1", post("/api/key-materials/approve"), Map.of("entries", List.of(Map.of("itemId", item, "id", id)), "password", PWD));
    }

    private long listed(long item) throws Exception {
        long id = pending("qa1", item, "0.1", 6);
        ok(approve(item, id));
        return id;
    }

    private long warehouse(String code) throws Exception {
        for (JsonNode w : read("/api/warehouses")) {
            if (code.equals(w.get("code").asText())) {
                return w.get("id").asLong();
            }
        }
        throw new AssertionError(code);
    }

    /** 采购收货 10 kg，待检；maker 为空是没登记生产企业。 */
    private long received(long item, String maker) throws Exception {
        String code = "KEYS-" + ++seq;
        long supplier = suppliers.qualify(ok(send("admin", post("/api/partners"), Map.of("code", code, "name", "供应商" + code, "kind", "SUPPLIER"))).get("id").asLong());
        JsonNode po = ok(send("purchase1", post("/api/purchase-orders"), Map.of("supplierId", supplier, "lines", List.of(Map.of("itemId", item, "qty", 10)))));
        Map<String, Object> line = new HashMap<>(Map.of("poLineId", po.get("lines").get(0).get("id").asLong(), "qty", 10, "extBatchNo", "LOT-" + seq,
                "warehouseId", warehouse("WH-MAIN")));
        if (maker != null) {
            line.put("makerName", maker);
        }
        String no = ok(send("purchase1", post("/api/purchase-orders/" + po.get("id").asLong() + "/receipts"), Map.of("lines", List.of(line)))).get("batchNos").get(0).asText();
        return batches.findByBatchNo(no).orElseThrow().getId();
    }

    private ResultActions take(String user, long batch, String qty, Map<String, Object> more) throws Exception {
        Map<String, Object> m = new HashMap<>(Map.of("qty", new BigDecimal(qty), "warehouseId", warehouse("WH-MAIN"), "location", "原料柜 01", "sealed", true));
        m.putAll(more);
        return send(user, post("/api/key-materials/batches/" + batch + "/samples"), m);
    }

    private ResultActions decide(long batch, String decision) throws Exception {
        return send("qa1", post("/api/quality/batches/" + batch + "/material-decision"), Map.of("decision", decision, "reportNo", "QC-1", "note", "检验完成", "password", PWD));
    }

    private QualityDecision decision(long batch) {
        return decisions.findByBatchIdOrderByIdDesc(batch).get(0);
    }

    private String no(long batch) {
        return batches.findById(batch).orElseThrow().getBatchNo();
    }

    private boolean todo(String kind, String ref) {
        return dashboard.summary().todos().stream().anyMatch(t -> t.kind().equals(kind) && t.toString().contains(ref));
    }

    private JsonNode row(long id) throws Exception {
        for (JsonNode r : read("/api/key-materials").get("rows")) {
            if (r.get("id").asLong() == id) {
                return r;
            }
        }
        throw new AssertionError(id);
    }

    // ---------- 目录 ----------

    @Test
    void anEntryIsSignedByAnotherPersonAndReplacesTheOldOne() throws Exception {
        long rm = item("RM");
        send("purchase1", post("/api/key-materials/items/" + rm), entry("0.1", 6)).andExpect(status().isForbidden());
        refused(send("qa1", post("/api/key-materials/items/" + item("PK")), entry("0.1", 6)), "只登记原料");
        long own = pending("qso1", rm, "0.1", 6);
        refused(send("qa1", post("/api/key-materials/items/" + rm), entry("0.2", 6)), "已有一条待签批");
        assertThat(todo("KEY_MATERIAL_SIGN", row(own).get("entryNo").asText())).isTrue();
        refused(approve(rm, own), "签批人不能是登记人");
        assertThat(ok(send("qso1", post("/api/key-materials/items/" + rm + "/" + own + "/reject"), Map.of("note", "数量写错"))).get("statusLabel").asText()).isEqualTo("已退回");

        long first = listed(rm);
        String since = row(first).get("effectiveFrom").asText();
        long second = pending("qa1", rm, "0.3", 12);
        assertThat(row(first).get("status").asText()).isEqualTo("APPROVED");
        ok(approve(rm, second));
        assertThat(row(first).get("status").asText()).isEqualTo("RETIRED");
        assertThat(row(first).get("retireReason").asText()).contains("替代");
        assertThat(row(second).get("effectiveFrom").asText()).isEqualTo(since);
        refused(approve(rm, second), "不能签批");

        ok(send("qso1", post("/api/key-materials/items/" + rm + "/" + second + "/retire"), Map.of("reason", "配方不再使用", "password", PWD)));
        assertThat(read("/api/key-materials/batches/" + received(rm, null)).get("listed").asBoolean()).isFalse();
    }

    // ---------- 留样 ----------

    @Test
    void aSampleComesOutOfStockWithTheLabelContent() throws Exception {
        long rm = item("RM");
        long batch = received(rm, null);
        refused(take("qa1", batch, "0.1", Map.of()), "不在关键原料目录内");
        listed(rm);
        assertThat(todo("RAW_SAMPLE_MISSING", no(batch))).isTrue();
        take("purchase1", batch, "0.1", Map.of("makerName", "甲厂")).andExpect(status().isForbidden());
        refused(take("qa1", batch, "0.05", Map.of("makerName", "甲厂")), "每批至少留 0.1 kg");
        refused(take("qa1", batch, "0.1", Map.of()), "没有登记生产企业");
        refused(take("qa1", batch, "0.1", Map.of("makerName", "甲厂", "sealed", false)), "请确认留样已经密封");
        refused(take("qa1", batch, "11", Map.of("makerName", "甲厂")), "库存不足");
        LocalDate until = batches.findById(batch).orElseThrow().getExpDate().plusMonths(6);
        refused(take("qa1", batch, "0.1", Map.of("makerName", "甲厂", "retainUntil", until.minusDays(1).toString())), "至少保存到 " + until);

        JsonNode done = ok(take("qa1", batch, "0.1", Map.of("makerName", "甲厂")));
        assertThat(done.get("state").asText()).isEqualTo("OK");
        JsonNode s = done.get("sample");
        assertThat(s.get("makerName").asText()).isEqualTo("甲厂");
        assertThat(s.get("spec").asText()).isEqualTo("纯度不低于 99%");
        assertThat(s.get("storageReq").asText()).isEqualTo("密封避光");
        assertThat(s.get("retainUntil").asText()).isEqualTo(until.toString());
        assertThat(inventory.onHand(batch)).isEqualByComparingTo("9.9");
        assertThat(todo("RAW_SAMPLE_MISSING", no(batch))).isFalse();
        refused(take("qa1", batch, "0.1", Map.of("makerName", "甲厂")), "已经登记过留样");
    }

    @Test
    void releaseRemindsByDefaultAndBlocksWhenTheRuleIsOn() throws Exception {
        long rm = item("RM");
        long id = listed(rm);
        long reminded = received(rm, "甲厂");
        ok(decide(reminded, "RELEASED"));
        assertThat(decision(reminded).getSampleStatus()).isEqualTo("MISSING");
        // 放行以后还有库存的，照样提醒补留
        assertThat(todo("RAW_SAMPLE_MISSING", no(reminded))).isTrue();

        Map<String, Object> on = Map.of("required", true, "reason", "目录已补齐", "password", PWD);
        send("purchase1", post("/api/purchase-rules/raw-sample"), on).andExpect(status().isForbidden());
        JsonNode view = ok(send("qso1", post("/api/purchase-rules/raw-sample"), on));
        assertThat(view.get("requireRawSample").asBoolean()).isTrue();
        assertThat(view.at("/rawSampleChanges/0/after").asText()).isEqualTo("不能检验放行");

        long blocked = received(rm, "甲厂");
        refused(decide(blocked, "RELEASED"), "是关键原料");
        ok(take("qa1", blocked, "0.1", Map.of()));
        ok(decide(blocked, "RELEASED"));
        assertThat(decision(blocked).getSampleStatus()).isEqualTo("OK");

        // 不合格的不要求留样，也不能再留
        long bad = received(rm, "甲厂");
        ok(decide(bad, "REJECTED"));
        assertThat(decision(bad).getSampleStatus()).isNull();
        refused(take("qa1", bad, "0.1", Map.of()), "不能登记留样");
        assertThat(todo("RAW_SAMPLE_MISSING", no(bad))).isFalse();

        // 不在目录内的不受影响
        long other = received(item("RM"), "甲厂");
        ok(decide(other, "RELEASED"));
        assertThat(decision(other).getSampleStatus()).isNull();
        assertThat(row(id).get("status").asText()).isEqualTo("APPROVED");
    }

    @Test
    void batchesReleasedBeforeTheMaterialWasListedAreNotChased() throws Exception {
        long rm = item("RM");
        long old = received(rm, "甲厂");
        ok(decide(old, "RELEASED"));
        // 收货时间早于列入目录的时间
        var b = batches.findById(old).orElseThrow();
        b.setCreatedAt(b.getCreatedAt().minusDays(1));
        batches.save(b);
        listed(rm);
        assertThat(todo("RAW_SAMPLE_MISSING", no(old))).isFalse();
        // 想补留的仍然可以留
        ok(take("qa1", old, "0.1", Map.of()));
    }

    @Test
    void useDestroyAndVoidKeepTheRecords() throws Exception {
        long rm = item("RM");
        listed(rm);
        long batch = received(rm, "甲厂");
        long wrong = ok(take("qa1", batch, "1", Map.of())).at("/sample/id").asLong();
        String base = "/api/key-materials/batches/" + batch + "/samples/";
        JsonNode voided = ok(send("qa1", post(base + wrong + "/void"), Map.of("reason", "数量填错")));
        assertThat(voided.get("statusLabel").asText()).isEqualTo("已作废");
        assertThat(inventory.onHand(batch)).isEqualByComparingTo("10");
        refused(send("qa1", post(base + wrong + "/use"), Map.of("qty", 1, "reason", "复检")), "已经作废");

        long id = ok(take("qa1", batch, "0.2", Map.of())).at("/sample/id").asLong();
        refused(send("qa1", post(base + id + "/use"), Map.of("qty", new BigDecimal("0.3"), "reason", "复检")), "只剩 0.2 kg");
        assertThat(ok(send("qa1", post(base + id + "/use"), Map.of("qty", new BigDecimal("0.05"), "reason", "复检"))).get("remainingQty").decimalValue()).isEqualByComparingTo("0.15");
        refused(send("qa1", post(base + id + "/void"), Map.of("reason", "x")), "已经领用过");
        Map<String, Object> destroy = Map.of("reason", "按危废处理，李四监督", "password", PWD);
        refused(send("qa1", post(base + id + "/destroy"), destroy), "保存期满后才能销毁");

        RawSample s = samples.findById(id).orElseThrow();
        s.setRetainUntil(BusinessTime.today().minusDays(1));
        samples.save(s);
        assertThat(todo("RAW_SAMPLE_EXPIRED", no(batch))).isTrue();
        // 换一个批次 id 取不到
        send("qa1", post("/api/key-materials/batches/" + received(rm, "甲厂") + "/samples/" + id + "/destroy"), destroy).andExpect(status().isNotFound());
        JsonNode gone = ok(send("qa1", post(base + id + "/destroy"), destroy));
        assertThat(gone.get("statusLabel").asText()).isEqualTo("已销毁");
        assertThat(gone.get("txns")).hasSize(2);
        assertThat(todo("RAW_SAMPLE_EXPIRED", no(batch))).isFalse();
        // 销毁不退回库存，已销毁的批次也不再要求留样
        assertThat(inventory.onHand(batch)).isEqualByComparingTo("9.8");
        assertThat(todo("RAW_SAMPLE_MISSING", no(batch))).isFalse();
    }

    @Test
    void correctingTheExpiryMovesTheRetentionDate() throws Exception {
        long rm = item("RM");
        listed(rm);
        long batch = received(rm, "甲厂");
        long id = ok(take("qa1", batch, "0.1", Map.of())).at("/sample/id").asLong();
        LocalDate exp = batches.findById(batch).orElseThrow().getExpDate().plusMonths(2);
        JsonNode c = ok(send("qa1", post("/api/batch-corrections/" + batch), Map.of("expDate", exp.toString(), "reason", "标签录错")));
        ok(send("qso1", post("/api/batch-corrections/" + batch + "/" + c.get("id").asLong() + "/approve"), Map.of("password", PWD)));
        assertThat(samples.findById(id).orElseThrow().getRetainUntil()).isEqualTo(exp.plusMonths(6));
    }

    @Test
    void onlyOneOfSeveralSimultaneousRegistrationsCounts() throws Exception {
        long rm = item("RM");
        listed(rm);
        long batch = received(rm, "甲厂");
        warehouse("WH-MAIN");
        send("qa1", get("/api/key-materials"), null);
        ExecutorService pool = Executors.newFixedThreadPool(5);
        try {
            List<Callable<Integer>> calls = IntStream.range(0, 5).<Callable<Integer>>mapToObj(i ->
                    () -> take("qa1", batch, "0.1", Map.of()).andReturn().getResponse().getStatus()).toList();
            long done = 0;
            for (var f : pool.invokeAll(calls)) {
                done += f.get() == 200 ? 1 : 0;
            }
            assertThat(done).isEqualTo(1);
        } finally {
            pool.shutdown();
        }
        assertThat(inventory.onHand(batch)).isEqualByComparingTo("9.9");
    }
}
