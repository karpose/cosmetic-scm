package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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

/** 原料资料的登记、签批，和复配原料的组分怎么参与配方校验。净含量都是 100 g，单耗的克数就是百分数。物质都是假的。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-raw-material;MODE=MySQL;DB_CLOSE_DELAY=-1")
class RawMaterialTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired PlmSteps plm;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private final Map<String, String> tokens = new HashMap<>();

    private JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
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

    private long rm(String code, String inci) throws Exception {
        Map<String, Object> d = new HashMap<>(Map.of("code", code, "name", "原料" + code, "itemType", "RM", "unit", "g", "active", true, "shelfMonths", 36));
        if (inci != null) d.put("inci", inci);
        return ok(send("admin", post("/api/items"), d)).get("id").asLong();
    }

    private long fg(String code) throws Exception {
        return ok(send("admin", post("/api/items"), Map.of("code", code, "name", "成品" + code, "itemType", "FG", "unit", "瓶", "active", true, "shelfMonths", 36, "netG", 100, "filingNo", "备案" + code))).get("id").asLong();
    }

    /** 物料 id、克数交替。 */
    private ResultActions bom(long fg, Object... lines) throws Exception {
        List<Map<String, Object>> list = new ArrayList<>();
        for (int i = 0; i < lines.length; i += 2) {
            list.add(Map.of("itemId", lines[i], "qtyPer", new BigDecimal((String) lines[i + 1]), "supplyMode", "BRAND"));
        }
        return send("admin", put("/api/boms/" + fg), Map.of("lines", list));
    }

    private void catalog(String kind, String inci, String cas, String max) throws Exception {
        Map<String, Object> row = new HashMap<>(Map.of("catalog", kind, "inciName", inci, "source", "测试目录"));
        if (cas != null) row.put("casNo", cas);
        if (max != null) row.put("maxPct", new BigDecimal(max));
        assertThat(ok(send("qa1", post("/api/regulatory/import"), Map.of("rows", List.of(row), "dryRun", false))).get("applied").asBoolean()).isTrue();
    }

    private static Map<String, Object> part(String inci, String cas, String pct, String max) {
        Map<String, Object> c = new HashMap<>(Map.of("cnName", "组分" + inci, "inciName", inci, "pct", new BigDecimal(pct)));
        if (cas != null) c.put("casNo", cas);
        if (max != null) c.put("maxPct", new BigDecimal(max));
        return c;
    }

    @SafeVarargs
    private static Map<String, Object> profile(String kind, String maker, Map<String, Object>... parts) {
        return new HashMap<>(Map.of("kind", kind, "makerName", maker, "components", List.of(parts)));
    }

    private JsonNode register(long item, Map<String, Object> req) throws Exception {
        return ok(send("purchase1", post("/api/raw-materials/" + item + "/profiles"), req));
    }

    private String url(long item, JsonNode p, String action) {
        return "/api/raw-materials/" + item + "/profiles/" + p.get("id").asLong() + "/" + action;
    }

    private JsonNode approved(long item, Map<String, Object> req) throws Exception {
        JsonNode p = register(item, req);
        plm.attach(OwnerType.RAW_MATERIAL, p.get("id").asLong());
        return ok(send("qso1", post(url(item, p, "approve")), Map.of("password", PWD)));
    }

    private List<String> violations(String fg) throws Exception {
        List<String> out = new ArrayList<>();
        read("qa1", "/api/regulatory/comparison").get("violations").forEach(v -> {
            if (fg.equals(v.get("fgCode").asText())) out.add(v.get("message").asText());
        });
        return out;
    }

    private JsonNode material(long id) throws Exception {
        for (JsonNode r : read("qa1", "/api/raw-materials").get("rows")) {
            if (r.get("itemId").asLong() == id) return r;
        }
        throw new AssertionError("没有这个原料");
    }

    @Test
    void componentsCountTowardsTheLimitByTheirShare() throws Exception {
        catalog("RESTRICTED", "Rm Limited A", null, "1");
        long blend = rm("RW-A1", "Rm Blend Name");
        long pure = rm("RW-A2", "Rm Limited A");
        long f = fg("RW-FA");
        // 没签批组成时查不出来
        approved(blend, profile("COMPOUND", "甲厂", part("Rm Limited A", null, "50", null), part("Rm Solvent A", null, "50", null)));
        // 只有复配原料：3 × 50% = 1.5%
        assertThat(refused(bom(f, blend, "3"))).contains("原料RW-A1中的组分Rm Limited A 浓度 1.5% 超出限量 1%");
        // 和单独加的同一物质合计：1 × 50% + 0.6 = 1.1%
        assertThat(refused(bom(f, blend, "1", pure, "0.6"))).contains("原料RW-A1中的组分Rm Limited A、原料RW-A2 是同一种物质，浓度合计 1.1% 超出限量 1%");
        // 正好等于上限的能过
        ok(bom(f, blend, "1", pure, "0.5"));
    }

    @Test
    void upperBoundOfARangeAndTheStricterMakerAreUsed() throws Exception {
        catalog("RESTRICTED", "Rm Limited B", "1234-56-6", "1");
        long blend = rm("RW-B1", null);
        long f = fg("RW-FB");
        // 按 CAS 号对上；含量 10%，上限 20%
        approved(blend, profile("COMPOUND", "甲厂", part("Rm Other B", "1234-56-6", "10", "20"), part("Rm Solvent B", null, "90", null)));
        ok(send("admin", post("/api/boms/" + f + "/check"), Map.of("lines", List.of(Map.of("itemId", blend, "qtyPer", 5, "supplyMode", "BRAND")))));
        assertThat(refused(bom(f, blend, "6"))).contains("浓度 1.2% 超出限量 1%");
        ok(bom(f, blend, "4"));
        plm.approveFirst();
        assertThat(violations("RW-FB")).isEmpty();
        // 另一家含量更高（30%）：两家取高的，不相加。4 × 30% = 1.2%
        JsonNode second = approved(blend, profile("COMPOUND", "乙厂", part("Rm Other B", "1234-56-6", "30", null), part("Rm Solvent B", null, "70", null)));
        assertThat(violations("RW-FB")).containsExactly("原料RW-B1中的组分Rm Other B 浓度 1.2% 超出限量 1%");
        ok(send("qso1", post(url(blend, second, "retire")), Map.of("reason", "不用这家", "password", PWD)));
        assertThat(violations("RW-FB")).isEmpty();
    }

    @Test
    void ownNameStopsCountingInFullOnlyWhenEveryMakerItemizesIt() throws Exception {
        catalog("RESTRICTED", "Rm Limited C", null, "1");
        long item = rm("RW-C1", "Rm Limited C");
        long f = fg("RW-FC");
        assertThat(refused(bom(f, item, "1.5"))).contains("原料RW-C1 浓度 1.5% 超出限量 1%");
        approved(item, profile("COMPOUND", "甲厂", part("rm limited c", null, "50", null), part("Rm Solvent C", null, "50", null)));
        // 1.5 × 50% = 0.75%
        ok(bom(f, item, "1.5"));
        plm.approveFirst();
        assertThat(violations("RW-FC")).isEmpty();
        // 另一家供的是单一成分：按全量算，1.5%，只报一次
        approved(item, profile("SINGLE", "乙厂"));
        assertThat(violations("RW-FC")).containsExactly("原料RW-C1 浓度 1.5% 超出限量 1%");
    }

    @Test
    void compositionWithoutTheOwnSubstanceDoesNotLoosenTheCheck() throws Exception {
        catalog("RESTRICTED", "Rm Limited D", null, "1");
        long item = rm("RW-D1", "Rm Limited D");
        approved(item, profile("COMPOUND", "甲厂", part("Rm X D", null, "50", null), part("Rm Y D", null, "50", null)));
        assertThat(refused(bom(fg("RW-FD"), item, "1.5"))).contains("原料RW-D1 浓度 1.5% 超出限量 1%");
    }

    @Test
    void bannedComponentBlocksFormulaPurchaseAndFlagsEffectiveOnes() throws Exception {
        catalog("BANNED", "Rm Banned E", null, null);
        long item = rm("RW-E1", "Rm Blend E");
        long f = fg("RW-FE");
        ok(bom(f, item, "1"));
        plm.approveFirst();
        JsonNode p = register(item, profile("FRAGRANCE", "香精厂", part("Rm Banned E", null, "0.5", null)));
        assertThat(violations("RW-FE")).isEmpty();
        plm.attach(OwnerType.RAW_MATERIAL, p.get("id").asLong());
        ok(send("qso1", post(url(item, p, "approve")), Map.of("password", PWD)));
        String message = "原料RW-E1（含禁用的组分Rm Banned E） 为禁用原料，不得进入配方";
        assertThat(violations("RW-FE")).containsExactly(message);
        assertThat(refused(bom(fg("RW-FE2"), item, "1"))).contains(message);
        long supplier = 0;
        for (JsonNode s : read("admin", "/api/partners")) {
            if ("SUPPLIER".equals(s.get("kind").asText()) && s.get("usable").asBoolean()) supplier = s.get("id").asLong();
        }
        assertThat(refused(send("purchase1", post("/api/purchase-orders"), Map.of("supplierId", supplier, "lines", List.of(Map.of("itemId", item, "qty", 1)))))).contains("禁用");
    }

    @Test
    void registrationIsValidated() throws Exception {
        long item = rm("RW-F1", "Rm F");
        String url = "/api/raw-materials/" + item + "/profiles";
        assertThat(refused(send("qa1", post(url), profile("COMPOUND", "甲厂", part("Rm F1", null, "100", null))))).contains("至少 2 个");
        assertThat(refused(send("qa1", post(url), profile("COMPOUND", "甲厂", part("Rm F1", null, "50", null), part("Rm F2", null, "49", null))))).contains("合计是 99%");
        assertThat(refused(send("qa1", post(url), profile("COMPOUND", "甲厂", part("Rm F1", null, "50", null), part("RM F1", null, "50", null))))).contains("重复");
        assertThat(refused(send("qa1", post(url), profile("COMPOUND", "甲厂", part("Rm F1", "1234-56-7", "50", null), part("Rm F2", null, "50", null))))).contains("CAS 号");
        assertThat(refused(send("qa1", post(url), profile("COMPOUND", "甲厂", part("Rm F1", null, "50", "40"), part("Rm F2", null, "50", null))))).contains("上限不能小于");
        assertThat(refused(send("qa1", post(url), profile("SINGLE", "甲厂", part("Rm F1", null, "50", null))))).contains("不用列组分");
        assertThat(refused(send("qa1", post(url), profile("SINGLE", " ")))).contains("生产商");
        assertThat(refused(send("qa1", post("/api/raw-materials/" + fg("RW-FF") + "/profiles"), profile("SINGLE", "甲厂")))).contains("不是原料");
        send("sales1", post(url), profile("SINGLE", "甲厂")).andExpect(status().isForbidden());
        mvc.perform(get("/api/raw-materials").header("Authorization", token("sales1"))).andExpect(status().isForbidden());
        // 0.05 的四舍五入差可以
        ok(send("qa1", post(url), profile("COMPOUND", "甲厂", part("Rm F1", null, "33.33", null), part("Rm F2", null, "66.62", null))));
        assertThat(refused(send("qa1", post(url), profile("SINGLE", "甲厂")))).contains("待签批");
    }

    @Test
    void approvalNeedsTheFileAndAnotherPersonAndReplacesTheOldOne() throws Exception {
        long item = rm("RW-G1", "Rm G");
        long f = fg("RW-FG");
        ok(bom(f, item, "1"));
        plm.approveFirst();
        assertThat(material(item).get("state").asText()).isEqualTo("MISSING");
        assertThat(material(item).get("usedBy").get(0).asText()).isEqualTo("RW-FG");

        JsonNode own = ok(send("qso1", post("/api/raw-materials/" + item + "/profiles"), profile("SINGLE", "甲厂")));
        plm.attach(OwnerType.RAW_MATERIAL, own.get("id").asLong());
        assertThat(refused(send("qso1", post(url(item, own, "approve")), Map.of("password", PWD)))).contains("登记人");
        ok(send("qso1", post(url(item, own, "reject")), Map.of("note", "重登")));

        JsonNode first = register(item, profile("SINGLE", "甲厂"));
        assertThat(material(item).get("state").asText()).isEqualTo("PENDING");
        assertThat(refused(send("qso1", post(url(item, first, "approve")), Map.of("password", PWD)))).contains("安全信息文件");
        plm.attach(OwnerType.RAW_MATERIAL, first.get("id").asLong());
        send("qa1", post(url(item, first, "approve")), Map.of("password", PWD)).andExpect(status().isForbidden());
        // 路径里的原料不对，当不存在
        send("qso1", post(url(rm("RW-G2", null), first, "approve")), Map.of("password", PWD)).andExpect(status().isNotFound());
        JsonNode done = ok(send("qso1", post(url(item, first, "approve")), Map.of("password", PWD)));
        // 第一次登记是补资料，不算来源变化
        assertThat(done.get("filingPending").asBoolean()).isFalse();
        assertThat(refused(send("qso1", post(url(item, first, "approve")), Map.of("password", PWD)))).contains("使用中");

        // 同一家内容没变，换一份新文件：旧的自动停用，不用维护备案
        JsonNode renewed = approved(item, profile("SINGLE", "甲厂"));
        assertThat(renewed.get("filingPending").asBoolean()).isFalse();
        assertThat(material(item).get("profiles").findValuesAsText("status")).containsExactly("APPROVED", "RETIRED", "REJECTED");

        // 增加一家生产商：已备案的成品要维护备案信息
        JsonNode added = approved(item, profile("SINGLE", "乙厂"));
        assertThat(added.get("filingProducts").asText()).isEqualTo("RW-FG");
        assertThat(filingTodos()).contains(added.get("profileNo").asText());
        ok(send("qa1", post(url(item, added, "filing")), Map.of("note", "已在平台更新生产商")));
        assertThat(refused(send("qa1", post(url(item, added, "filing")), Map.of("note", "再记一次")))).contains("没有待处理");
        assertThat(filingTodos()).doesNotContain(added.get("profileNo").asText());
    }

    private List<String> filingTodos() throws Exception {
        List<String> out = new ArrayList<>();
        read("qa1", "/api/dashboard").get("todos").forEach(t -> {
            if ("RAW_MATERIAL_FILING".equals(t.get("kind").asText())) out.add(t.get("ref").asText());
        });
        return out;
    }

    @Test
    void waterNeedsNoSafetyFile() throws Exception {
        long item = rm("RW-W1", "Rm Water");
        JsonNode p = register(item, profile("WATER", "自制"));
        ok(send("qso1", post(url(item, p, "approve")), Map.of("password", PWD)));
    }

    /** 手算：复配 10 g × 40% = 4%，加单独的 2 g，合计 6%；另一组分 10 × 60% = 6%。 */
    @Test
    void ingredientListAndProductFileUseTheComposition() throws Exception {
        long blend = rm("RW-H1", null);
        long pure = rm("RW-H2", "Rm Shared H");
        long f = fg("RW-FH");
        ok(bom(f, blend, "10", pure, "2"));
        plm.approveFirst();
        String list = "/api/compliance/products/" + f + "/ingredients";
        assertThat(read("qa1", list).get("problems").toString()).contains("没有签批过组成的原料：原料RW-H1、原料RW-H2");
        approved(blend, profile("COMPOUND", "甲厂", part("Rm Shared H", null, "40", null), part("Rm Other H", null, "60", null)));
        JsonNode out = read("qa1", list);
        assertThat(out.get("lines").size()).isEqualTo(2);
        for (JsonNode l : out.get("lines")) {
            assertThat(l.get("pct").decimalValue()).isEqualByComparingTo("6");
            assertThat(l.get("from").asText()).isEqualTo("原料RW-H1");
        }
        assertThat(out.get("problems").toString()).contains("合计 12%").contains("组成的原料：原料RW-H2。").doesNotContain("没填 INCI");
        JsonNode source = read("qa1", "/api/plm/pif/" + f).get("formulaLines").get(0).get("sources").get(0);
        assertThat(source.get("makerName").asText()).isEqualTo("甲厂");
        assertThat(source.get("composition").asText()).contains("组分Rm Shared H（Rm Shared H）40%");
    }
}
