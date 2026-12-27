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
import com.cosmetic.scm.domain.FilingReviewSubject;
import com.cosmetic.scm.domain.OwnerType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 产品和规格的关联、配方跟随、共用备案；产品执行的标准的登记、签批、随备案生效和核对。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-product-standard;MODE=MySQL;DB_CLOSE_DELAY=-1")
class ProductSpecStandardTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired SupplierSteps suppliers;
    @Autowired PlmSteps plm;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;
    @Autowired JdbcTemplate jdbc;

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

    private Map<String, Object> itemReq(String code, String type, int net, String filingNo) {
        Map<String, Object> m = new HashMap<>(Map.of("code", code, "name", "物料" + code, "itemType", type, "unit", "g", "active", true, "shelfMonths", 36));
        if ("FG".equals(type)) {
            m.put("netG", net);
        }
        if (filingNo != null) {
            m.put("filingNo", filingNo);
        }
        return m;
    }

    private long item(String code, String type, int net, String filingNo) throws Exception {
        return ok(send("admin", post("/api/items"), itemReq(code, type, net, filingNo))).get("id").asLong();
    }

    private static Map<String, Object> line(long item, String qty) {
        return Map.of("itemId", item, "qtyPer", new BigDecimal(qty), "supplyMode", "BRAND");
    }

    private long effective(long fg) {
        return jdbc.queryForObject("select id from formula_version where fg_item_id = ? and status = 'EFFECTIVE'", Long.class, fg);
    }

    private BigDecimal qty(long fg, long rm) {
        return jdbc.queryForObject("select l.qty_per from bom_line l join bom b on b.id = l.bom_id where b.fg_item_id = ? and l.item_id = ?", BigDecimal.class, fg, rm);
    }

    /** 30 g 主规格：原料 a 6 g、b 3 g，加包材；返回 fg、a、b、pk。 */
    private long[] product(String code) throws Exception {
        long a = item(code + "-A", "RM", 0, null);
        long b = item(code + "-B", "RM", 0, null);
        long pk = item(code + "-PK", "PK", 0, null);
        long fg = item(code, "FG", 30, "备案" + code);
        ok(send("admin", put("/api/boms/" + fg), Map.of("lines", List.of(line(a, "6"), line(b, "3"), line(pk, "1")))));
        plm.approveFirst();
        return new long[] {fg, a, b, pk};
    }

    private Map<String, Object> link(long spec) {
        return Map.of("itemId", spec, "reason", "同一备案凭证", "password", PWD);
    }

    private long filing(long fg, Long version, String kind, Map<String, Object> more) throws Exception {
        Map<String, Object> m = new HashMap<>(Map.of("fgItemId", fg, "filingType", "GENERAL", "applyKind", kind));
        m.put("formulaVersionId", version);
        m.putAll(more);
        long id = ok(send("qa1", post("/api/plm/filings"), m)).get("id").asLong();
        plm.attach(OwnerType.PRODUCT_FILING, id);
        return id;
    }

    private JsonNode review(long id) throws Exception {
        return ok(send("qso1", post("/api/plm/filings/" + id + "/review"), FilingSteps.allPass(FilingReviewSubject.FILING, PWD)));
    }

    private JsonNode finish(long id, String no) throws Exception {
        ok(send("qa1", post("/api/plm/filings/" + id + "/submit"), Map.of("submittedDate", time.today().toString())));
        return ok(send("qa1", post("/api/plm/filings/" + id + "/complete"), Map.of("filingNo", no, "filedDate", time.today().toString())));
    }

    private long factory(String code) throws Exception {
        return suppliers.qualify(ok(send("admin", post("/api/partners"), Map.of("code", code, "name", "工厂" + code, "kind", "OEM", "qualified", true, "active", true,
                "licenseNo", "许" + code, "licenseExpiry", time.today().plusYears(2).toString()))).get("id").asLong());
    }

    private static Map<String, Object> indicator(String section, String name, Object min, Object max, String criteria, String... measures) {
        Map<String, Object> m = new HashMap<>(Map.of("section", section, "name", name, "measures", List.of(measures)));
        m.put("minValue", min);
        m.put("maxValue", max);
        m.put("criteria", criteria);
        return m;
    }

    private Map<String, Object> standard(long fg, long version, List<Long> raw, int months) {
        return new HashMap<>(Map.of("fgItemId", fg, "formulaVersionId", version, "ingredients", raw.stream().map(r -> Map.of("itemId", r, "purpose", "保湿")).toList(),
                "processSummary", "机密工艺", "usageMethod", "涂抹", "storageCondition", "阴凉", "shelfMonths", months, "changeNote", "首版",
                "lines", List.of(indicator("SENSORY", "颜色", null, null, "无色"), indicator("MICRO_CHEM", "pH", 5, 7, null, "BATCH_TEST"))));
    }

    private JsonNode row(long fg) throws Exception {
        for (JsonNode r : read("sales1", "/api/plm/standards")) {
            if (r.get("fgItemId").asLong() == fg) {
                return r;
            }
        }
        throw new AssertionError("没有 " + fg);
    }

    @Test
    void pendingProcessRevisionBlocksChangeClosure() throws Exception {
        var p = product("PROC1");
        var body = standard(p[0],effective(p[0]),List.of(p[1],p[2]),36);
        String api = "/api/plm/standards";
        long first = ok(send("qa1",post(api),body)).get("id").asLong();
        ok(send("qso1",post(api+"/"+first+"/approve"),Map.of("password",PWD)));
        long id = ok(send("sales1",post("/api/changes"),Map.of("title","调整工艺","changeType","PROCESS","reason","测试","description","调整温度")))
                .at("/change/id").asLong();
        String change = "/api/changes/"+id;
        body.put("processSummary","新工艺");
        assertThat(refused(send("qa1",post(api+"?changeId="+id),body))).contains("实施中");
        ok(send("qa1",post(change+"/assess"),Map.of("risk","LOW","impact","工艺","needFiling",false,"needStability",false,
                "needLabel",false,"needValidation",false)));
        ok(send("qso1",post(change+"/approve"),Map.of("password",PWD)));
        jdbc.update("update plm_policy set enforced=true where policy_code='CHANGE_FOR_PROCESS'");
        try {
            assertThat(refused(send("qa1",post(api),body))).contains("工艺变更");
            var second = ok(send("qa1",post(api+"?changeId="+id),body));
            assertThat(second.get("changeId").asLong()).isEqualTo(id);
            assertThat(refused(send("qso1",post(change+"/close"),Map.of("password",PWD,"note","完成")))).contains("工艺标准");
            ok(send("qso1",post(api+"/"+second.get("id").asLong()+"/approve"),Map.of("password",PWD)));
            ok(send("qso1",post(change+"/close"),Map.of("password",PWD,"note","完成")));
        } finally {
            jdbc.update("update plm_policy set enforced=false where policy_code='CHANGE_FOR_PROCESS'");
        }
    }

    @Test
    void mainProjectCanCoordinateOtherSpecs() throws Exception {
        long main = product("GROUP1")[0];
        long big = item("GROUP1-60","FG",60,null);
        send("qso1",post("/api/plm/products/"+main+"/specs"),link(big)).andExpect(status().isOk());
        var ids = new java.util.ArrayList<Long>();
        String path = "/api/npd/projects";
        for (long fg : List.of(main,big)) {
            long id = ok(send("qa1",post(path),Map.of("name","系列"+fg,"category","面霜","filingType","GENERAL",
                    "targetLaunch",time.today().plusDays(20).toString()))).at("/project/id").asLong();
            ok(send("admin",post(path+"/"+id+"/approve"), Map.of()));
            ok(send("qa1",post(path+"/"+id+"/link"), Map.of("fgItemId",fg)));
            ids.add(id);
        }
        String url = path+"/"+ids.get(0)+"/development";
        var link = Map.of("kind","SPEC","title","系列","specProjectId",ids.get(1));
        send("qa1",post(url),link).andExpect(status().isOk());
        assertThat(refused(send("qa1",post(url),link))).contains("已纳入");
        assertThat(read("qa1",url).get("specs")).hasSize(2);
        assertThat(read("qa1",path+"/"+ids.get(0)).get("checks").toString()).contains("系列规格");
        long entry = read("qa1",url).at("/entries/0/id").asLong();
        send("qa1",post(url+"/"+entry),Map.of("accept",false,"note","分开上市")).andExpect(status().isOk());
        assertThat(read("qa1",path+"/"+ids.get(0)).get("checks").toString()).doesNotContain("系列规格");
    }

    @Test
    void specsShareTheFilingAndFollowTheFormula() throws Exception {
        long[] p = product("SP1");
        long main = p[0];
        long big = item("SP1-60", "FG", 60, null);
        long pk2 = item("SP1-PK2", "PK", 0, null);
        String url = "/api/plm/products/" + main + "/specs";
        send("qa1", post(url), link(big)).andExpect(status().isForbidden());
        assertThat(refused(send("qso1", post(url), Map.of("itemId", big, "reason", "x", "password", "wrong")))).contains("密码");
        assertThat(refused(send("qso1", post(url), link(main)))).contains("同一个成品");
        assertThat(refused(send("qso1", post(url), link(item("SP1-X", "FG", 60, "备案别的"))))).contains("两个产品");
        // 自己已有配方、原料对不上的不能关联
        long odd = item("SP1-ODD", "FG", 60, null);
        ok(send("admin", put("/api/boms/" + odd), Map.of("lines", List.of(line(p[1], "12"), line(p[2], "7")))));
        plm.approveFirst();
        assertThat(refused(send("qso1", post(url), link(odd)))).contains("配方不一致").contains("SP1-B").doesNotContain("SP1-A");

        send("qso1", post(url), link(big)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select filing_no from item where id = ?", String.class, big)).isEqualTo("备案SP1");
        assertThat(refused(send("qso1", post(url), link(big)))).contains("已经和别的规格关联");
        assertThat(refused(send("qso1", post("/api/plm/products/" + big + "/specs"), link(odd)))).contains("自己是其他规格");

        // 首版：原料折算好带出，改了就不行；包材各用各的
        JsonNode raw = read("prod1", "/api/plm/products/" + big + "/formula-lines");
        assertThat(raw).hasSize(2);
        assertThat(raw.get(0).get("qtyPer").decimalValue()).isEqualByComparingTo("12");
        mvc.perform(get("/api/plm/products/" + big + "/formula-lines").header("Authorization", token("sales1"))).andExpect(status().isForbidden());
        assertThat(refused(send("admin", put("/api/boms/" + big), Map.of("lines", List.of(line(p[1], "12"), line(p[2], "5"), line(pk2, "1")))))).contains("应为 6，现在 5");
        ok(send("admin", put("/api/boms/" + big), Map.of("lines", List.of(line(p[1], "12"), line(p[2], "6"), line(pk2, "1")))));
        plm.approveFirst();

        // 主数据：跟着主规格，净含量锁住，主规格不能先停用
        Map<String, Object> req = itemReq("SP1-60", "FG", 60, "备案SP1");
        req.put("shelfMonths", 24);
        assertThat(refused(send("admin", put("/api/items/" + big), req))).contains("请改主规格");
        assertThat(refused(send("admin", put("/api/items/" + main), itemReq("SP1", "FG", 40, "备案SP1")))).contains("净含量");
        req = itemReq("SP1", "FG", 30, "备案SP1");
        req.put("active", false);
        assertThat(refused(send("admin", put("/api/items/" + main), req))).contains("不能停用");
        req.put("active", true);
        req.put("shelfMonths", 24);
        ok(send("admin", put("/api/items/" + main), req));
        assertThat(jdbc.queryForObject("select shelf_months from item where id = ?", Integer.class, big)).isEqualTo(24);

        // 备案、合规资料、执行的标准都只在主规格登记
        assertThat(refused(send("qa1", post("/api/plm/filings"), Map.of("fgItemId", big, "filingType", "GENERAL", "applyKind", "INITIAL")))).contains("主规格");
        assertThat(refused(send("qa1", post("/api/compliance/docs"), Map.of("fgItemId", big, "docType", "SAFETY", "title", "x", "evaluator", "x", "docDate", time.today().toString())))).contains("主规格");
        assertThat(refused(send("qa1", post("/api/plm/standards"), standard(big, effective(big), List.of(p[1], p[2]), 24)))).contains("主规格");

        // 主规格配方变更：备案完成、签批后，60 g 的跟着出新版本，包材不动，编号一起换
        long before = effective(big);
        long v2 = ok(send("admin", post("/api/plm/formulas/" + main + "/draft"), Map.of("changeNote", "b 加量", "lines", List.of(line(p[1], "6"), line(p[2], "3.6"), line(p[3], "1"))))).get("id").asLong();
        ok(send("admin", post("/api/plm/versions/" + v2 + "/submit"), Map.of()));
        long f = filing(main, v2, "CHANGE", Map.of("changes", FilingSteps.formulaChange()));
        review(f);
        finish(f, "备案SP1-2");
        ok(send("qso1", post("/api/plm/versions/" + v2 + "/approve"), Map.of("password", PWD)));
        assertThat(qty(big, p[2])).isEqualByComparingTo("7.2");
        assertThat(qty(big, pk2)).isEqualByComparingTo("1");
        assertThat(effective(big)).isNotEqualTo(before);
        assertThat(jdbc.queryForObject("select main_version_id from formula_version where id = ?", Long.class, effective(big))).isEqualTo(v2);
        assertThat(jdbc.queryForObject("select filing_no from item where id = ?", String.class, big)).isEqualTo("备案SP1-2");
        // 只换主规格包材的，其他规格不动
        before = effective(big);
        long v3 = ok(send("admin", post("/api/plm/formulas/" + main + "/draft"), Map.of("changeNote", "换盒", "lines", List.of(line(p[1], "6"), line(p[2], "3.6"), line(pk2, "1"))))).get("id").asLong();
        ok(send("admin", post("/api/plm/versions/" + v3 + "/submit"), Map.of()));
        ok(send("qso1", post("/api/plm/versions/" + v3 + "/approve"), Map.of("password", PWD)));
        assertThat(effective(big)).isEqualTo(before);

        // 下单认主规格的备案；没完工不能解除，解除后编号清空
        long factory = factory("SPF1");
        long mo = ok(send("prod1", post("/api/mfg-orders"), Map.of("factoryId", factory, "fgItemId", big, "plannedQty", 10, "plannedDate", time.today().toString()))).get("id").asLong();
        assertThat(read("prod1", "/api/mfg-orders/readiness?factoryId=" + factory + "&fgItemId=" + big).toString()).contains("备案SP1-2");
        Map<String, Object> un = Map.of("reason", "改做另一个产品", "password", PWD);
        assertThat(refused(send("qso1", post(url + "/" + big + "/unlink"), un))).contains("没完工的生产单");
        ok(send("prod1", post("/api/mfg-orders/" + mo + "/cancel"), Map.of("reason", "测试")));
        for (JsonNode r : read("viewer1", "/api/plm/products")) {
            if (r.get("main").get("itemId").asLong() == main) {
                assertThat(r.get("specs")).hasSize(1);
            }
        }
        send("qso1", post(url + "/" + big + "/unlink"), un).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select filing_no from item where id = ?", String.class, big)).isNull();
        assertThat(jdbc.queryForList("select action from audit_log where target = 'SP1-60'", String.class)).contains("关联产品规格", "解除产品规格");
    }

    @Test
    void standardIsSignedThenFiledAndCheckedAgainstOtherRecords() throws Exception {
        long[] p = product("ST1");
        long fg = p[0];
        List<Long> raw = List.of(p[1], p[2]);
        assertThat(row(fg).get("state").asText()).isEqualTo("MISSING");
        send("purchase1", post("/api/plm/standards"), standard(fg, effective(fg), raw, 36)).andExpect(status().isForbidden());
        assertThat(refused(send("qa1", post("/api/plm/standards"), standard(fg, effective(fg), List.of(p[1]), 36)))).contains("2 种原料");
        Map<String, Object> bad = standard(fg, effective(fg), raw, 36);
        bad.put("lines", List.of(indicator("SENSORY", "颜色", null, null, "无色"), indicator("MICRO_CHEM", "pH", 5, 7, null)));
        assertThat(refused(send("qa1", post("/api/plm/standards"), bad))).contains("质量管理措施");
        bad.put("lines", List.of(indicator("SENSORY", "颜色", null, null, null), indicator("MICRO_CHEM", "pH", 5, 7, null, "BATCH_TEST")));
        assertThat(refused(send("qa1", post("/api/plm/standards"), bad))).contains("颜色");
        bad.put("lines", List.of(indicator("MICRO_CHEM", "pH", 5, 7, null, "BATCH_TEST")));
        assertThat(refused(send("qa1", post("/api/plm/standards"), bad))).contains("感官指标");

        // QSO 自己登记的不能自己签批；退回后重新登记
        long own = ok(send("qso1", post("/api/plm/standards"), standard(fg, effective(fg), raw, 36))).get("id").asLong();
        assertThat(refused(send("qso1", post("/api/plm/standards/" + own + "/approve"), Map.of("password", PWD)))).contains("不能是登记人");
        assertThat(refused(send("qa1", post("/api/plm/standards"), standard(fg, effective(fg), raw, 36)))).contains("还在待签批");
        assertThat(row(fg).get("state").asText()).isEqualTo("PENDING");
        ok(send("qso1", post("/api/plm/standards/" + own + "/reject"), Map.of("note", "换人登记")));
        long v1 = ok(send("qa1", post("/api/plm/standards"), standard(fg, effective(fg), raw, 24))).get("id").asLong();
        send("qa1", post("/api/plm/standards/" + v1 + "/approve"), Map.of("password", PWD)).andExpect(status().isForbidden());
        JsonNode s = ok(send("qso1", post("/api/plm/standards/" + v1 + "/approve"), Map.of("password", PWD)));
        assertThat(s.get("versionNo").asInt()).isEqualTo(2);
        assertThat(s.get("standardNo").asText()).isEqualTo("备案ST1");
        assertThat(s.get("lines").get(1).get("limitText").asText()).contains("5").contains("7");
        assertThat(refused(send("qso1", post("/api/plm/standards/" + v1 + "/approve"), Map.of("password", PWD)))).contains("已签批");

        // 老备案没登记哪一版，使用期限也对不上
        assertThat(row(fg).get("problems").toString()).contains("还没有登记填报的是哪一版").contains("使用期限是 24 个月");
        long filed = jdbc.queryForObject("select id from product_filing where fg_item_id = ? and status = 'FILED'", Long.class, fg);
        Map<String, Object> declare = Map.of("standardId", v1, "reason", "按备案资料", "password", PWD);
        send("qa1", post("/api/plm/filings/" + filed + "/standard"), declare).andExpect(status().isForbidden());
        assertThat(refused(send("qso1", post("/api/plm/filings/" + filed + "/standard"), Map.of("standardId", own, "reason", "x", "password", PWD)))).contains("已签批的版本");
        ok(send("qso1", post("/api/plm/filings/" + filed + "/standard"), declare));
        assertThat(row(fg).get("filedVersion").asInt()).isEqualTo(2);

        // 新的一版签批了还要变更备案：审核通过时带上，完成后成为现行
        long v2 = ok(send("qa1", post("/api/plm/standards"), standard(fg, effective(fg), raw, 36))).get("id").asLong();
        long change = filing(fg, effective(fg), "CHANGE", Map.of("changes", List.of(Map.of("item", "STANDARD", "detail", "延长使用期限"))));
        assertThat(read("qso1", "/api/plm/filings/" + change + "/review-facts").toString()).contains("还没有签批新的一版");
        ok(send("qso1", post("/api/plm/standards/" + v2 + "/approve"), Map.of("password", PWD)));
        assertThat(row(fg).get("problems").toString()).contains("要办理变更");
        // 另一条只改标签的变更先办完，沿用原来那一版
        long label = filing(fg, null, "CHANGE", Map.of("changes", List.of(Map.of("item", "LABEL", "detail", "改版"))));
        assertThat(review(label).get("standardId").isNull()).isTrue();
        assertThat(finish(label, "备案ST1").get("standardVersionNo").asInt()).isEqualTo(2);
        assertThat(review(change).get("standardVersionNo").asInt()).isEqualTo(3);
        finish(change, "备案ST1");
        assertThat(row(fg).get("state").asText()).isEqualTo("OK");
        assertThat(ok(send("qa1", get("/api/plm/standards/" + v2), Map.of())).get("current").asBoolean()).isTrue();

        // 质量标准比执行的标准宽、逐批检验的没标出厂检验
        long spec = ok(send("qa1", post("/api/quality/specs"), Map.of("itemId", fg, "changeNote", "首版", "lines", List.of(
                Map.of("name", "ph", "minValue", 5, "maxValue", 8), Map.of("name", "外观", "criteria", "正常", "factoryTest", true))))).get("id").asLong();
        assertThat(row(fg).get("state").asText()).isEqualTo("OK");
        ok(send("qso1", post("/api/quality/specs/" + spec + "/approve"), Map.of("password", PWD)));
        assertThat(row(fg).get("problems").toString()).contains("没有标成出厂检验项目").contains("宽");
        assertThat(read("qa1", "/api/dashboard").get("todos").toString()).contains("产品执行的标准要处理");

        // 全成分和工艺不给销售、只读账号看
        for (String u : List.of("sales1", "viewer1")) {
            for (String url : List.of("/api/plm/standards/" + v2, "/api/plm/products/" + fg + "/standards", "/api/reports/product-standards")) {
                mvc.perform(get(url).header("Authorization", token(u))).andExpect(status().isForbidden());
            }
        }
        assertThat(read("qa1", "/api/plm/pif/" + fg).get("standard").get("versionNo").asInt()).isEqualTo(3);
    }

    /** 两个规格各有一条同一编号的备案记录：注销是整个产品的，解除关联后不能恢复成有效的。 */
    @Test
    void cancellingTheFilingAlsoEndsTheOtherSpecsOwnRecord() throws Exception {
        long[] p = product("SC1");
        long main = p[0];
        long big = item("SC1-60", "FG", 60, "备案SC1");
        ok(send("admin", put("/api/boms/" + big), Map.of("lines", List.of(line(p[1], "12"), line(p[2], "6")))));
        plm.approveFirst();
        String url = "/api/plm/products/" + main + "/specs";
        send("qso1", post(url), link(big)).andExpect(status().isOk());
        ok(send("qso1", post("/api/plm/products/" + main + "/cancel-filing"), Map.of("kind", "VOLUNTARY", "cancelledOn", time.today().toString(), "reason", "停产", "password", PWD)));
        send("qso1", post(url + "/" + big + "/unlink"), Map.of("reason", "分开管理", "password", PWD)).andExpect(status().isOk());
        assertThat(jdbc.queryForList("select status from product_filing where fg_item_id = ?", String.class, big)).containsExactly("CANCELLED");
        assertThat(refused(send("prod1", post("/api/mfg-orders"), Map.of("factoryId", factory("SCF1"), "fgItemId", big, "plannedQty", 10, "plannedDate", time.today().toString())))).contains("已经注销");
        assertThat(refused(send("qso1", post(url), link(item("SC1-90", "FG", 90, null))))).contains("主规格").contains("已经注销");
    }

    @Test
    void linkingRefusesWhatWouldBeLeftBehind() throws Exception {
        long[] p = product("SL1");
        long big = item("SL1-60", "FG", 60, null);
        ok(send("admin", put("/api/boms/" + big), Map.of("lines", List.of(line(p[1], "12"), line(p[2], "6")))));
        plm.approveFirst();
        String url = "/api/plm/products/" + p[0] + "/specs";
        // 待签批的标准：关联以后只看主规格的，这一版就没有地方签批了
        long s = ok(send("qa1", post("/api/plm/standards"), standard(big, effective(big), List.of(p[1], p[2]), 36))).get("id").asLong();
        assertThat(refused(send("qso1", post(url), link(big)))).contains("待签批").contains("执行的标准");
        ok(send("qso1", post("/api/plm/standards/" + s + "/reject"), Map.of("note", "改在主规格登记")));

        // 主规格停用的不能关联启用的规格，也不能单独启用其他规格
        Map<String, Object> off = itemReq("SL1", "FG", 30, "备案SL1");
        off.put("active", false);
        ok(send("admin", put("/api/items/" + p[0]), off));
        assertThat(refused(send("qso1", post(url), link(big)))).contains("已停用");
        Map<String, Object> spec = itemReq("SL1-60", "FG", 60, null);
        spec.put("active", false);
        ok(send("admin", put("/api/items/" + big), spec));
        send("qso1", post(url), link(big)).andExpect(status().isOk());
        spec.put("filingNo", "备案SL1");
        spec.put("active", true);
        assertThat(refused(send("admin", put("/api/items/" + big), spec))).contains("请先启用主规格");
        off.put("active", true);
        ok(send("admin", put("/api/items/" + p[0]), off));
        ok(send("admin", put("/api/items/" + big), spec));

        // 解除后配方版本不再指向主规格
        assertThat(jdbc.queryForObject("select main_version_id from formula_version where id = ?", Long.class, effective(big))).isEqualTo(effective(p[0]));
        send("qso1", post(url + "/" + big + "/unlink"), Map.of("reason", "分开管理", "password", PWD)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select main_version_id from formula_version where id = ?", Long.class, effective(big))).isNull();
    }

    @Test
    void demoSerumIsFiledWithItsStandard() throws Exception {
        long serum = jdbc.queryForObject("select id from item where code = 'FG-SER-001'", Long.class);
        assertThat(row(serum).get("state").asText()).isEqualTo("OK");
    }
}
