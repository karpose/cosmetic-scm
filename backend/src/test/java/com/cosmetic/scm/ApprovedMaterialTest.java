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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.audit.AuditRepository;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.AuditResult;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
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

/** 合格物料供应商名录（V88）：登记签批、下单收货放行时核对、采购规则开关、批量导入。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-approved-list;MODE=MySQL;DB_CLOSE_DELAY=-1")
class ApprovedMaterialTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static int seq;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired SupplierSteps suppliers;
    @Autowired BatchRepository batches;
    @Autowired QualityDecisionRepository decisions;
    @Autowired AuditRepository audits;
    @Autowired TimeProvider time;
    @Autowired com.cosmetic.scm.purchase.PurchaseRuleRepository rules;

    private final Map<String, String> tokens = new HashMap<>();
    private long supplier;
    private long item;

    @BeforeEach
    void freshSupplierAndMaterial() throws Exception {
        var r = rules.current();
        r.setRequireListedSource(false);
        rules.save(r);
        int n = ++seq;
        supplier = ok(send("admin", post("/api/partners"), Map.of("code", "AML-S" + n, "name", "供应商" + n, "kind", "SUPPLIER"))).get("id").asLong();
        suppliers.qualify(supplier);
        item = ok(send("admin", post("/api/items"), Map.of("code", "AML-M" + n, "name", "原料" + n, "itemType", "RM", "unit", "kg",
                "shelfMonths", 24, "banned", false, "active", true))).get("id").asLong();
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

    private ResultActions register(String user, String maker) throws Exception {
        return send(user, post("/api/approved-materials/suppliers/" + supplier), Map.of("itemId", item, "makerName", maker,
                "qualityReq", "符合内控标准", "basis", "现场审核合格"));
    }

    private ResultActions approve(String user, long... ids) throws Exception {
        List<Map<String, Long>> refs = new ArrayList<>();
        for (long id : ids) refs.add(Map.of("supplierId", supplier, "id", id));
        return send(user, post("/api/approved-materials/approve"), Map.of("entries", refs, "password", PWD));
    }

    private long listed(String maker) throws Exception {
        long id = ok(register("purchase1", maker)).get("id").asLong();
        ok(approve("qso1", id));
        return id;
    }

    private ResultActions retire(long id) throws Exception {
        return send("qso1", post("/api/approved-materials/suppliers/" + supplier + "/" + id + "/retire"), Map.of("reason", "连续两批不合格", "password", PWD));
    }

    private ResultActions order(String maker) throws Exception {
        Map<String, Object> line = new HashMap<>(Map.of("itemId", item, "qty", 10));
        if (maker != null) line.put("makerName", maker);
        return send("purchase1", post("/api/purchase-orders"), Map.of("supplierId", supplier, "lines", List.of(line)));
    }

    private JsonNode receive(JsonNode po, String maker) throws Exception {
        long wh = 0;
        for (JsonNode w : ok(send("admin", get("/api/warehouses"), null))) {
            if ("WH-MAIN".equals(w.get("code").asText())) wh = w.get("id").asLong();
        }
        Map<String, Object> line = new HashMap<>(Map.of("poLineId", po.get("lines").get(0).get("id").asLong(), "qty", 10,
                "extBatchNo", "EXT-" + ++seq, "warehouseId", wh));
        if (maker != null) line.put("makerName", maker);
        return ok(send("purchase1", post("/api/purchase-orders/" + po.get("id").asLong() + "/receipts"), Map.of("lines", List.of(line))));
    }

    private Batch batch(JsonNode received) {
        return batches.findByBatchNo(received.get("batchNos").get(0).asText()).orElseThrow();
    }

    private ResultActions release(Batch b) throws Exception {
        return send("qa1", post("/api/quality/batches/" + b.getId() + "/material-decision"),
                Map.of("decision", "RELEASED", "reportNo", "R-" + b.getId(), "note", "测试", "password", PWD));
    }

    private QualityDecision decision(Batch b) {
        return decisions.findAll().stream().filter(d -> d.getBatchId().equals(b.getId())).findFirst().orElseThrow();
    }

    private void require(boolean on) throws Exception {
        ok(send("qso1", post("/api/purchase-rules/listed-source"), Map.of("required", on, "reason", "测试", "password", PWD)));
    }

    private String lastAudit(String action, String ref) {
        return audits.findAll().stream().filter(a -> a.getAction().equals(action) && a.getTarget().equals(ref))
                .reduce((x, y) -> y).orElseThrow().getDetail();
    }

    @Test
    void registeredByPurchasingAndSignedByTheQualityHead() throws Exception {
        long id = ok(register("purchase1", "甲厂")).get("id").asLong();
        refused(register("qa1", " 甲 厂"), "已有一条待签批");
        send("sales1", post("/api/approved-materials/suppliers/" + supplier), Map.of("itemId", item, "makerName", "乙厂", "qualityReq", "x", "basis", "x"))
                .andExpect(status().isForbidden());
        approve("qa1", id).andExpect(status().isForbidden());
        JsonNode e = ok(approve("qso1", id)).get(0);
        assertThat(e.get("status").asText()).isEqualTo("APPROVED");
        assertThat(e.get("usable").asBoolean()).isTrue();
        assertThat(e.get("entryNo").asText()).startsWith("AML");
        refused(approve("qso1", id), "不能签批");
        // 登记人不能签自己的
        long own = ok(register("qso1", "乙厂")).get("id").asLong();
        refused(approve("qso1", own), "签批人不能是登记人");
    }

    @Test
    void missingContentFinishedGoodsAndUnqualifiedSuppliersAreRefused() throws Exception {
        send("purchase1", post("/api/approved-materials/suppliers/" + supplier), Map.of("itemId", item, "makerName", "甲厂", "qualityReq", " ", "basis", "x"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("质量要求")));
        long fg = 0;
        for (JsonNode i : ok(send("admin", get("/api/items"), null))) if ("FG".equals(i.get("itemType").asText())) fg = i.get("id").asLong();
        refused(send("purchase1", post("/api/approved-materials/suppliers/" + supplier), Map.of("itemId", fg, "makerName", "甲厂", "qualityReq", "x", "basis", "x")), "是成品");
        long id = ok(register("purchase1", "甲厂")).get("id").asLong();
        suppliers.audit(supplier, time.today(), AuditResult.FAIL);
        refused(approve("qso1", id), "还没有审核合格");
    }

    /** 一批里有一条不行，其他的也不生效。 */
    @Test
    void signingABatchIsAllOrNothing() throws Exception {
        long good = ok(register("purchase1", "甲厂")).get("id").asLong();
        long own = ok(register("qso1", "乙厂")).get("id").asLong();
        refused(approve("qso1", good, own), "签批人不能是登记人");
        assertThat(entry(good).get("status").asText()).isEqualTo("PENDING");
    }

    private JsonNode entry(long id) throws Exception {
        for (JsonNode r : ok(send("qa1", get("/api/approved-materials"), null)).get("rows")) if (r.get("id").asLong() == id) return r;
        throw new AssertionError("没有这条名录");
    }

    @Test
    void aNewVersionReplacesTheOldOneAndRejectedOnesDoNotCount() throws Exception {
        long first = listed("甲厂");
        long second = ok(register("qa1", "甲 厂")).get("id").asLong();
        assertThat(entry(first).get("status").asText()).as("签批前旧的照用").isEqualTo("APPROVED");
        ok(approve("qso1", second));
        assertThat(entry(first).get("status").asText()).isEqualTo("RETIRED");
        assertThat(entry(first).get("retireReason").asText()).contains("替代");
        ok(order("甲厂"));

        long third = ok(register("qa1", "丙厂")).get("id").asLong();
        ok(send("qso1", post("/api/approved-materials/suppliers/" + supplier + "/" + third + "/reject"), Map.of("note", "缺检验报告")));
        assertThat(entry(third).get("rejectNote").asText()).isEqualTo("缺检验报告");
        assertThat(lastAudit("新建采购单", ok(order("丙厂")).get("poNo").asText())).contains("生产企业 丙厂").contains("名录内的是");
    }

    @Test
    void ordersOutsideTheListOnlyRemindUntilTheRuleIsSwitchedOn() throws Exception {
        String no = ok(order(null)).get("poNo").asText();
        assertThat(lastAudit("新建采购单", no)).contains("下单时提醒").contains("没有列入合格物料供应商名录");
        JsonNode gap = gap();
        assertThat(gap.get("openPos").asInt()).isEqualTo(1);
        assertThat(gap.get("state").asText()).isEqualTo("NONE");

        send("qa1", post("/api/purchase-rules/listed-source"), Map.of("required", true, "reason", "x", "password", PWD)).andExpect(status().isForbidden());
        require(true);
        refused(order(null), "不能下单");
        register("purchase1", "甲厂").andExpect(status().isOk());
        refused(order("甲厂"), "还没有签批，不能下单");
        long id = 0;
        for (JsonNode r : ok(send("qa1", get("/api/approved-materials"), null)).get("rows")) if (r.get("itemId").asLong() == item) id = r.get("id").asLong();
        ok(approve("qso1", id));
        assertThat(gap()).isNull();
        // 没写生产企业、名录里只有一家：用那一家
        assertThat(ok(order(null)).get("lines").get(0).get("makerName").asText()).isEqualTo("甲厂");
        refused(order("乙厂"), "不在合格物料供应商名录内");
    }

    private JsonNode gap() throws Exception {
        for (JsonNode g : ok(send("qa1", get("/api/approved-materials"), null)).get("gaps")) if (g.get("itemId").asLong() == item) return g;
        return null;
    }

    /** 移出名录的来源不看开关，一律不能再下单；已经下的单收货时提醒。 */
    @Test
    void removedSourcesCannotBeOrderedAndOpenOrdersAreNamed() throws Exception {
        long id = listed("甲厂");
        JsonNode po = ok(order(null));
        JsonNode out = ok(retire(id));
        assertThat(out.get("openPoNos").get(0).asText()).isEqualTo(po.get("poNo").asText());
        refused(order(null), "已移出合格物料供应商名录");
        JsonNode warnings = ok(send("purchase1", get("/api/purchase-orders/" + po.get("id").asLong() + "/receipt-warnings"), null));
        assertThat(warnings.toString()).contains("已移出合格物料供应商名录");
        Batch b = batch(receive(po, "甲厂"));
        ok(release(b));
        assertThat(decision(b).getSourceStatus()).isEqualTo("REMOVED");
        // 重新登记签批后又能买
        long again = ok(register("purchase1", "甲厂")).get("id").asLong();
        refused(order("甲厂"), "已移出");
        ok(approve("qso1", again));
        ok(order("甲厂"));
    }

    @Test
    void theReceiptRecordsWhoActuallyMadeIt() throws Exception {
        listed("甲厂");
        JsonNode po = ok(order(null));
        Batch b = batch(receive(po, "乙厂"));
        assertThat(b.getMakerName()).isEqualTo("乙厂");
        assertThat(lastAudit("采购收货", po.get("poNo").asText())).contains("实际由 乙厂 生产，采购单写的是 甲厂").contains("不在合格物料供应商名录内");
        ok(release(b));
        assertThat(decision(b).getSourceStatus()).isEqualTo("OTHER_MAKER");
        assertThat(lastAudit("物料检验放行", b.getBatchNo())).contains("放行时提醒");
    }

    @Test
    void theMakerCanBeFilledInBeforeReleaseButNotAfter() throws Exception {
        listed("甲厂");
        Batch b = batch(receive(ok(order(null)), null));
        assertThat(b.getMakerName()).as("不拿采购单上的顶替").isNull();
        require(true);
        refused(release(b), "没有登记生产企业");
        assertThat(quarantine(b).get("state").asText()).isEqualTo("MAKER_UNKNOWN");
        assertThat(quarantine(b).get("blocked").asBoolean()).isTrue();

        send("sales1", post("/api/approved-materials/batches/" + b.getId() + "/maker"), Map.of("makerName", "甲厂")).andExpect(status().isForbidden());
        JsonNode v = ok(send("qa1", post("/api/approved-materials/batches/" + b.getId() + "/maker"), Map.of("makerName", "甲 厂")));
        assertThat(v.get("makerName").asText()).as("用名录里的写法").isEqualTo("甲厂");
        assertThat(v.get("state").asText()).isEqualTo("LISTED");
        ok(release(b));
        assertThat(batches.findById(b.getId()).orElseThrow().getStatus()).isEqualTo(BatchStatus.RELEASED);
        assertThat(decision(b).getSourceStatus()).isEqualTo("LISTED");
        refused(send("qa1", post("/api/approved-materials/batches/" + b.getId() + "/maker"), Map.of("makerName", "乙厂")), "只有待检的批次");
    }

    private JsonNode quarantine(Batch b) throws Exception {
        for (JsonNode r : ok(send("qa1", get("/api/approved-materials/quarantine"), null))) if (r.get("batchId").asLong() == b.getId()) return r;
        throw new AssertionError("待检批次里没有 " + b.getBatchNo());
    }

    /** 不合格不受名录限制，否则来路不明的货判不了不合格、退不了供应商。 */
    @Test
    void rejectingIsNeverBlocked() throws Exception {
        Batch b = batch(receive(ok(order(null)), null));
        require(true);
        refused(release(b), "不能放行");
        ok(send("qa1", post("/api/quality/batches/" + b.getId() + "/material-decision"),
                Map.of("decision", "REJECTED", "reportNo", "R-" + b.getId(), "note", "来源不明", "password", PWD)));
        assertThat(decision(b).getSourceStatus()).isNull();
    }

    @Test
    void checkEndpointServesOrderAndQuoteForms() throws Exception {
        String url = "/api/approved-materials/check?supplierIds=" + supplier + "&itemIds=" + item;
        JsonNode before = ok(send("purchase1", get(url), null)).get(0);
        assertThat(before.get("state").asText()).isEqualTo("NONE");
        assertThat(before.get("blocked").asBoolean()).isFalse();
        listed("甲厂");
        listed("乙厂");
        JsonNode after = ok(send("purchase1", get(url), null)).get(0);
        assertThat(after.get("text").isNull()).isTrue();
        assertThat(after.get("makers").size()).isEqualTo(2);
        // 名录里有两家时不能替人选
        assertThat(ok(order(null)).get("lines").get(0).get("makerName").isNull()).isTrue();
    }

    @Test
    void theSwitchIsRecordedWithItsReason() throws Exception {
        require(true);
        JsonNode r = ok(send("qa1", get("/api/purchase-rules"), null));
        assertThat(r.get("requireListedSource").asBoolean()).isTrue();
        assertThat(r.get("listedSourceChanges").get(0).get("reason").asText()).isEqualTo("测试");
    }

    private Map<String, Object> row(String supplierCode, String itemCode, String maker) {
        return Map.of("supplierCode", supplierCode, "itemCode", itemCode, "makerName", maker, "makerAddress", "", "qualityReq", "符合内控标准", "basis", "历年供货合格");
    }

    @Test
    void importIsCheckedFirstAndLeavesEverythingPending() throws Exception {
        String s = "AML-S" + suffix(supplier, "/api/partners");
        String i = "AML-M" + suffix(item, "/api/items");
        JsonNode bad = ok(send("qa1", post("/api/approved-materials/import"), Map.of("dryRun", false, "rows", List.of(
                row(s, i, "甲厂"), row(s.toLowerCase(), i, "甲 厂"), row("NO-SUCH", i, "甲厂"), row(s, i, " ")))));
        assertThat(bad.get("applied").asBoolean()).isFalse();
        assertThat(bad.get("errors").toString()).contains("\"line\":3", "重复", "\"line\":4", "不存在", "\"line\":5", "生产企业");
        JsonNode good = ok(send("qa1", post("/api/approved-materials/import"), Map.of("dryRun", false, "rows", List.of(row(s, i, "甲厂"), row(s, i, "乙厂")))));
        assertThat(good.get("applied").asBoolean()).isTrue();
        assertThat(good.get("created").asInt()).isEqualTo(2);
        JsonNode rows = ok(send("qa1", get("/api/approved-materials"), null)).get("rows");
        List<Long> ids = new ArrayList<>();
        rows.forEach(r -> {
            if (r.get("itemId").asLong() == item) {
                assertThat(r.get("status").asText()).isEqualTo("PENDING");
                ids.add(r.get("id").asLong());
            }
        });
        assertThat(ids).hasSize(2);
        ok(approve("qso1", ids.get(0), ids.get(1)));
        assertThat(ok(send("qa1", post("/api/approved-materials/import"), Map.of("dryRun", true, "rows", List.of(row(s, i, "甲厂"))))).get("errors").toString())
                .contains("已在名录内");
    }

    private String suffix(long id, String url) throws Exception {
        for (JsonNode x : ok(send("admin", get(url), null))) if (x.get("id").asLong() == id) return x.get("code").asText().substring(5);
        throw new AssertionError();
    }

    /** 自查第 12 项和上线检查：示例数据里面霜彩盒待签批，面霜由自有工厂做。 */
    @Test
    void goLiveCheckNamesMaterialsWithoutAListedSource() throws Exception {
        JsonNode checks = ok(send("admin", get("/api/golive"), null));
        assertThat(checks.toString()).contains("合格物料供应商名录").contains("PK-BOX-004");
    }

    /** 自查第 12 项：禾川在做的精华液，品牌供料都在名录内；移出一条后要列出来。 */
    @Test
    void selfCheckItemTwelveListsBrandSuppliedMaterialsWithoutASource() throws Exception {
        LocalDate today = time.today();
        long check = ok(send("qa1", post("/api/qms/self-checks"), Map.of("periodFrom", today.minusDays(30).toString(), "periodTo", today.toString()))).get("check").get("id").asLong();
        assertThat(itemTwelve(check)).doesNotContain("没有列入合格物料供应商名录");
        JsonNode ha = null;
        for (JsonNode r : ok(send("qa1", get("/api/approved-materials"), null)).get("rows")) if ("RM-HA-003".equals(r.get("itemCode").asText())) ha = r;
        ok(send("qso1", post("/api/approved-materials/suppliers/" + ha.get("supplierId").asLong() + "/" + ha.get("id").asLong() + "/retire"), Map.of("reason", "测试", "password", PWD)));
        assertThat(itemTwelve(check)).contains("1 种品牌供料没有列入合格物料供应商名录").contains("透明质酸钠");
        listed("甲厂");
        Batch b = batch(receive(ok(order(null)), "乙厂"));
        ok(release(b));
        assertThat(itemTwelve(check)).contains("供应商或生产企业不在合格名录内");
    }

    private String itemTwelve(long check) throws Exception {
        for (JsonNode e : ok(send("qa1", get("/api/qms/self-checks/" + check + "/evidence"), null))) if (e.get("itemNo").asInt() == 12) return e.get("details").toString();
        throw new AssertionError();
    }

    @Test
    void salesSeesTheListButNotWhichMakersTheFormulaRecordsName() throws Exception {
        for (JsonNode r : ok(send("sales1", get("/api/approved-materials"), null)).get("rows")) {
            assertThat(r.get("rawProfile").isNull()).isTrue();
        }
        long gly = 0;
        for (JsonNode x : ok(send("admin", get("/api/items"), null))) if ("RM-GLY-002".equals(x.get("code").asText())) gly = x.get("id").asLong();
        assertThat(ok(send("sales1", get("/api/approved-materials/prefill?itemId=" + gly), null)).get("makers").size()).isZero();
        assertThat(ok(send("purchase1", get("/api/approved-materials/prefill?itemId=" + gly), null)).get("makers").get(0).asText()).isEqualTo("示例油脂化工");
    }
}
