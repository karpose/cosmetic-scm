package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.OwnerType;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 检验报告和功效依据：登记、签批、共用、作废，以及齐不齐的判断。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-product-evidence;MODE=MySQL;DB_CLOSE_DELAY=-1")
class ProductEvidenceTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired SupplierSteps suppliers;
    @Autowired PlmSteps plm;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;

    private final Map<String, String> tokens = new HashMap<>();

    private JsonNode body(ResultActions r) throws Exception {
        String s = r.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return s.isEmpty() ? json.nullNode() : json.readTree(s);
    }

    private JsonNode ok(ResultActions r) throws Exception {
        return body(r.andExpect(status().isOk()));
    }

    private String refused(ResultActions r) throws Exception {
        return body(r.andExpect(status().isBadRequest())).get("message").asText();
    }

    private String token(String user) throws Exception {
        if (!tokens.containsKey(user)) {
            tokens.put(user, "Bearer " + ok(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(Map.of("username", user, "password", "admin".equals(user) ? "Admin@123456" : PWD))))).get("token").asText());
        }
        return tokens.get(user);
    }

    private ResultActions send(String user, MockHttpServletRequestBuilder req, Object data) throws Exception {
        return mvc.perform(req.header("Authorization", token(user)).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(data)));
    }

    private JsonNode read(String user, String url) throws Exception {
        return ok(mvc.perform(get(url).header("Authorization", token(user))));
    }

    private long product(String code) throws Exception {
        long rm = ok(send("admin", post("/api/items"), Map.of("code", code + "-RM", "name", "原料" + code, "itemType", "RM", "unit", "g", "active", true, "shelfMonths", 36))).get("id").asLong();
        long fg = ok(send("admin", post("/api/items"), Map.of("code", code, "name", "成品" + code, "itemType", "FG", "unit", "瓶", "active", true, "shelfMonths", 36, "netG", 100,
                "filingNo", "备案" + code))).get("id").asLong();
        ok(send("admin", put("/api/boms/" + fg), Map.of("lines", List.of(Map.of("itemId", rm, "qtyPer", BigDecimal.ONE, "supplyMode", "BRAND")))));
        plm.approveFirst();
        return fg;
    }

    private long factory(String code) throws Exception {
        return suppliers.qualify(ok(send("admin", post("/api/partners"), Map.of("code", code, "name", "工厂" + code, "kind", "OEM", "qualified", true, "active", true,
                "licenseNo", "许" + code, "licenseExpiry", time.today().plusYears(2).toString()))).get("id").asLong());
    }

    private void claims(long fg, String... names) throws Exception {
        ok(send("qa1", put("/api/compliance/products/" + fg + "/claims"), Map.of("claims", java.util.Arrays.stream(names).map(n -> Map.of("claim", n)).toList())));
    }

    private Map<String, Object> doc(long fg, String type, Map<String, Object> evidence) {
        return Map.of("fgItemId", fg, "docType", type, "title", "报告", "evaluator", "机构", "docDate", time.today().toString(), "evidence", evidence);
    }

    private Map<String, Object> test(String category, String lab) {
        return Map.of("category", category, "outcome", "PASS", "labKind", lab, "labName", "检验机构", "reportNo", "R-" + category, "reportDate", time.today().toString());
    }

    private Map<String, Object> waived() {
        return Map.of("category", "TOXICOLOGY", "outcome", "WAIVED", "waiverBasis", "GENERAL_ASSESSED", "content", "许可证和安全评估齐全");
    }

    private Map<String, Object> eval(String claim, String lab, String source, String... methods) {
        return Map.of("claim", claim, "methods", List.of(methods), "labKind", lab, "labName", "评价机构", "methodSource", source, "result", "有效");
    }

    private ResultActions create(long fg, String type, Map<String, Object> evidence) throws Exception {
        return send("qa1", post("/api/compliance/docs"), doc(fg, type, evidence));
    }

    private ResultActions approve(long id) throws Exception {
        plm.attach(OwnerType.COMPLIANCE_DOC, id);
        return send("qso1", post("/api/compliance/docs/" + id + "/approve"), Map.of("password", PWD));
    }

    private long approved(ResultActions created) throws Exception {
        long id = ok(created).get("id").asLong();
        ok(approve(id));
        return id;
    }

    private JsonNode row(long fg) throws Exception {
        for (JsonNode r : read("qa1", "/api/compliance/evidence")) {
            if (r.get("fgItemId").asLong() == fg) {
                return r;
            }
        }
        throw new AssertionError(fg);
    }

    private String state(long fg, String title) throws Exception {
        for (JsonNode n : row(fg).get("needs")) {
            if (n.get("title").asText().equals(title)) {
                return n.get("state").asText();
            }
        }
        return null;
    }

    @Test
    void demoSerumIsCompleteAndCreamIsNot() throws Exception {
        for (JsonNode r : read("viewer1", "/api/compliance/evidence")) {
            String open = r.get("needs").toString();
            if ("FG-CRM-002".equals(r.get("fgCode").asText())) {
                assertThat(open).contains("MISSING").contains("必须做人体功效评价试验");
            } else if (r.get("versionNo").asInt() == 1 && open.contains("人体功效评价试验，CD")) {
                assertThat(open).doesNotContain("MISSING");
            }
        }
        assertThat(read("qa1", "/api/dashboard").get("todos").toString()).contains("检验报告或功效依据不全");
        assertThat(read("admin", "/api/golive").toString()).contains("检验报告和功效依据");
        mvc.perform(get("/api/reports/product-evidence").header("Authorization", token("qa1"))).andExpect(status().isOk());
    }

    @Test
    void registersApprovesAndPublishes() throws Exception {
        long fg = product("EV-A");
        long f1 = factory("EV-F1");
        assertThat(state(fg, "宣称的功效")).isEqualTo("MISSING");
        send("sales1", put("/api/compliance/products/" + fg + "/claims"), Map.of("claims", List.of(Map.of("claim", "CLEANSING")))).andExpect(status().isForbidden());
        assertThat(refused(send("qa1", put("/api/compliance/products/" + fg + "/claims"), Map.of("claims", List.of(Map.of("claim", "NEW_EFFICACY")))))).contains("具体内容");
        assertThat(refused(send("qa1", put("/api/compliance/products/" + fg + "/claims"), Map.of("claims", List.of(Map.of("claim", "SUNSCREEN", "physicalOnly", true)))))).contains("不适用");
        claims(fg, "CLEANSING", "ANTI_WRINKLE");
        assertThat(state(fg, "清洁")).isEqualTo("NA");
        assertThat(state(fg, "抗皱")).isEqualTo("MISSING");
        assertThat(state(fg, "人体安全性试验")).isEqualTo("NA");

        // 检验报告：要写样品，宣称抗皱的不能自检，微生物与理化不能免
        assertThat(refused(create(fg, "TEST_REPORT", Map.of("tests", List.of(test("MICRO_CHEM", "REGISTERED")))))).contains("哪家生产企业");
        Map<String, Object> self = Map.of("factoryId", f1, "sampleLot", "L1", "tests", List.of(test("MICRO_CHEM", "SELF")));
        assertThat(refused(create(fg, "TEST_REPORT", self))).contains("抗皱").contains("自检");
        assertThat(refused(create(fg, "TEST_REPORT", Map.of("tests", List.of(Map.of("category", "MICRO_CHEM", "outcome", "WAIVED", "waiverBasis", "NOT_REQUIRED", "content", "x")))))).contains("不能免");
        // 不合格的可以留档，不能签批
        long failed = ok(create(fg, "TEST_REPORT", Map.of("factoryId", f1, "sampleLot", "L0", "tests", List.of(Map.of("category", "MICRO_CHEM", "outcome", "FAIL", "labKind", "REGISTERED",
                "labName", "机构", "reportNo", "R0", "reportDate", time.today().toString()))))).get("id").asLong();
        assertThat(refused(approve(failed))).contains("不合格");
        ok(send("qso1", post("/api/compliance/docs/" + failed + "/reject"), Map.of("note", "不合格")));

        long report = ok(create(fg, "TEST_REPORT", Map.of("factoryId", f1, "sampleLot", "L1", "tests", List.of(test("MICRO_CHEM", "REGISTERED"), waived())))).get("id").asLong();
        assertThat(state(fg, "微生物与理化检验")).isEqualTo("PENDING");
        ok(approve(report));
        assertThat(state(fg, "微生物与理化检验")).isEqualTo("OK");
        assertThat(state(fg, "毒理学试验")).isEqualTo("OK");

        // 功效：没登记的宣称不能写，抗皱只有文献不行
        assertThat(refused(create(fg, "EFFICACY", Map.of("evals", List.of(eval("ACNE", "OTHER", "OTHER", "HUMAN")))))).contains("没有登记宣称祛痘");
        assertThat(refused(create(fg, "EFFICACY", Map.of("evals", List.of(eval("ANTI_WRINKLE", "SELF", "NONE", "LITERATURE")))))).contains("文献只能搭配");
        long efficacy = approved(create(fg, "EFFICACY", Map.of("evals", List.of(eval("ANTI_WRINKLE", "OTHER", "OTHER", "CONSUMER", "LITERATURE")))));
        assertThat(state(fg, "抗皱")).isEqualTo("OK");
        // 已备案的还要公布摘要
        assertThat(state(fg, "功效依据摘要")).isEqualTo("MISSING");
        assertThat(refused(send("qa1", post("/api/compliance/docs/" + report + "/summary"), Map.of("publishedOn", time.today().toString(), "ref", "x")))).contains("只有功效宣称依据");
        ok(send("qa1", post("/api/compliance/docs/" + efficacy + "/summary"), Map.of("publishedOn", time.today().toString(), "ref", "备案平台")));
        assertThat(row(fg).get("needs").toString()).doesNotContain("MISSING").doesNotContain("PENDING");

        // 宣称改了：原来的依据不够用，备案类别也不对
        claims(fg, "SUNSCREEN");
        assertThat(state(fg, "防晒")).isEqualTo("MISSING");
        assertThat(state(fg, "产品类别")).isEqualTo("MISSING");
        assertThat(state(fg, "毒理学试验")).isEqualTo("MISSING");
        assertThat(state(fg, "人体安全性试验")).isEqualTo("MISSING");
        assertThat(read("admin", "/api/audit?action=" + "登记产品宣称").toString()).contains("防晒");
    }

    @Test
    void everyFiledFactoryNeedsItsOwnMicroReport() throws Exception {
        long fg = product("EV-B");
        long f1 = factory("EV-F2");
        long f2 = factory("EV-F3");
        long filing = 0;
        for (JsonNode f : read("qa1", "/api/plm/filings")) {
            if (f.get("fgItemId").asLong() == fg) {
                filing = f.get("id").asLong();
            }
        }
        ok(send("qso1", post("/api/plm/filings/" + filing + "/factories"), Map.of("factoryIds", List.of(f1, f2), "reason", "按凭证", "password", PWD)));
        approved(create(fg, "TEST_REPORT", Map.of("factoryId", f1, "sampleLot", "L1", "tests", List.of(test("MICRO_CHEM", "REGISTERED"), test("TOXICOLOGY", "REGISTERED")))));
        assertThat(state(fg, "微生物与理化检验（工厂EV-F2）")).isEqualTo("OK");
        assertThat(state(fg, "微生物与理化检验（工厂EV-F3）")).isEqualTo("MISSING");
        assertThat(state(fg, "毒理学试验")).isEqualTo("OK");
    }

    @Test
    void sharedReportsDependOnTheRepresentativeProduct() throws Exception {
        long a = product("EV-C");
        long b = product("EV-D");
        long f1 = factory("EV-F4");
        claims(a, "MOISTURIZING");
        claims(b, "MOISTURIZING", "SOOTHING");
        long report = ok(create(a, "TEST_REPORT", Map.of("factoryId", f1, "sampleLot", "L1", "tests", List.of(test("MICRO_CHEM", "REGISTERED"), waived())))).get("id").asLong();
        Map<String, Object> share = Map.of("sharedFromId", report, "shareNote", "只有香精不同", "tests", List.of(Map.of("category", "MICRO_CHEM")));
        assertThat(refused(create(b, "TEST_REPORT", share))).contains("已签批");
        ok(approve(report));
        assertThat(refused(create(b, "TEST_REPORT", Map.of("sharedFromId", report, "tests", List.of(Map.of("category", "MICRO_CHEM")))))).contains("为什么近似");
        // 免于提交的依据是产品自己的，不能共用
        assertThat(refused(create(b, "TEST_REPORT", Map.of("sharedFromId", report, "shareNote", "x", "tests", List.of(Map.of("category", "TOXICOLOGY")))))).contains("没有合格的毒理学试验");
        JsonNode shared = ok(create(b, "TEST_REPORT", share));
        assertThat(shared.get("factoryName").asText()).isEqualTo("工厂EV-F4");
        assertThat(shared.get("tests").get(0).get("reportNo").asText()).isEqualTo("R-MICRO_CHEM");
        ok(approve(shared.get("id").asLong()));
        assertThat(state(b, "微生物与理化检验")).isEqualTo("OK");
        // 共用来的不能再给别人共用
        assertThat(refused(create(a, "TEST_REPORT", Map.of("sharedFromId", shared.get("id").asLong(), "shareNote", "x", "tests", List.of(Map.of("category", "MICRO_CHEM")))))).contains("自己做的");

        long efficacy = approved(create(a, "EFFICACY", Map.of("evals", List.of(eval("MOISTURIZING", "SELF", "NONE", "LITERATURE")))));
        assertThat(refused(create(b, "EFFICACY", Map.of("sharedFromId", efficacy, "shareNote", "等效", "evals", List.of(Map.of("claim", "SOOTHING")))))).contains("没有舒缓的评价");
        approved(create(b, "EFFICACY", Map.of("sharedFromId", efficacy, "shareNote", "等效", "evals", List.of(Map.of("claim", "MOISTURIZING")))));
        assertThat(state(b, "保湿")).isEqualTo("OK");

        // 说明里可能写到配方，销售看不到；代表产品的报告作废，共用的也不算了
        assertThat(read("sales1", "/api/compliance/docs").toString()).doesNotContain("只有香精不同");
        assertThat(read("qa1", "/api/compliance/docs").toString()).contains("只有香精不同");
        ok(send("qso1", post("/api/compliance/docs/" + report + "/void"), Map.of("note", "报告撤回")));
        assertThat(state(b, "微生物与理化检验")).isEqualTo("MISSING");
        ok(send("qso1", post("/api/compliance/docs/" + efficacy + "/void"), Map.of("note", "撤回")));
        assertThat(state(b, "保湿")).isEqualTo("MISSING");
    }
}
