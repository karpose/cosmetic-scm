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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.master.RegulatedSubstance;
import com.cosmetic.scm.master.RegulatedSubstanceRepository;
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

/** 法规目录的施行日期：没到日期只提前核对、不拦；到了日期自动换成新的一版。物质都是编的。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-reg-date;MODE=MySQL;DB_CLOSE_DELAY=-1")
class RegulatoryEffectiveDateTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;
    @Autowired PlmSteps plm;
    @Autowired RegulatedSubstanceRepository substances;

    private final Map<String, String> tokens = new HashMap<>();

    private ResultActions send(String user, MockHttpServletRequestBuilder req, Object body) throws Exception {
        if (!tokens.containsKey(user)) {
            String pwd = user.equals("admin") ? "Admin@123456" : DemoDataLoader.DEMO_PASSWORD;
            tokens.put(user, json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("username", user, "password", pwd)))).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString()).get("token").asText());
        }
        req.header("Authorization", "Bearer " + tokens.get(user));
        if (body != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        return mvc.perform(req);
    }

    private JsonNode ok(ResultActions r) throws Exception {
        return json.readTree(r.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private Map<String, Object> rule(String catalog, String inci, String max, LocalDate from) {
        Map<String, Object> m = new HashMap<>(Map.of("catalog", catalog, "inciName", inci, "source", "测试数据"));
        if (max != null) m.put("maxPct", new BigDecimal(max));
        if (from != null) m.put("effectiveFrom", from.toString());
        return m;
    }

    @SafeVarargs
    private JsonNode load(boolean dryRun, Map<String, Object>... rows) throws Exception {
        return ok(send("qa1", post("/api/regulatory/import"), Map.of("dryRun", dryRun, "rows", List.of(rows))));
    }

    private JsonNode applied(JsonNode r) {
        assertThat(r.get("applied").asBoolean()).as(r.toString()).isTrue();
        return r;
    }

    private long material(String code, String inci) throws Exception {
        return ok(send("admin", post("/api/items"), Map.of("code", code, "name", "原料" + code, "itemType", "RM", "unit", "kg", "banned", false, "active", true,
                "shelfMonths", 36, "inci", inci))).get("id").asLong();
    }

    private long product(String code) throws Exception {
        return ok(send("admin", post("/api/items"), Map.of("code", code, "name", "成品" + code, "itemType", "FG", "unit", "瓶", "banned", false, "active", true,
                "shelfMonths", 36, "netG", 100, "filingNo", "备案" + code))).get("id").asLong();
    }

    private Object line(long item, String qty) {
        return Map.of("itemId", item, "qtyPer", new BigDecimal(qty), "supplyMode", "BRAND");
    }

    private ResultActions formula(long fg, Object... lines) throws Exception {
        return send("admin", put("/api/boms/" + fg), Map.of("lines", List.of(lines)));
    }

    /** 版本号 → 状态。 */
    private Map<Integer, String> states(String inci) throws Exception {
        Map<Integer, String> out = new HashMap<>();
        List<Long> ids = substances.findByInciKeyIn(List.of(inci.toLowerCase())).stream().map(RegulatedSubstance::getId).toList();
        for (JsonNode n : ok(send("qa1", get("/api/regulatory"), null))) {
            if (ids.contains(n.get("id").asLong())) {
                out.put(version(inci, n.get("id").asLong()), n.get("state").asText());
            }
        }
        return out;
    }

    private int version(String inci, long id) {
        return substances.findByInciKeyIn(List.of(inci.toLowerCase())).stream().filter(s -> s.getId() == id).findFirst().orElseThrow().getVersionNo();
    }

    private ResultActions retire(String inci, int version) throws Exception {
        long id = substances.findByInciKeyIn(List.of(inci.toLowerCase())).stream().filter(s -> s.getVersionNo() == version).findFirst().orElseThrow().getId();
        return send("qa1", post("/api/regulatory/" + id + "/retire"), Map.of("reason", "测试"));
    }

    /** 相当于施行日到了。 */
    private void arrive(String inci, int version) {
        RegulatedSubstance s = substances.findByInciKeyIn(List.of(inci.toLowerCase())).stream().filter(x -> x.getVersionNo() == version).findFirst().orElseThrow();
        s.setEffectiveFrom(time.today());
        substances.save(s);
    }

    private List<String> todos(String user, String kind, String code) throws Exception {
        List<String> out = new ArrayList<>();
        for (JsonNode t : ok(send(user, get("/api/dashboard"), null)).get("todos")) {
            if (kind.equals(t.get("kind").asText()) && t.toString().contains(code)) out.add(t.toString());
        }
        return out;
    }

    private JsonNode upcoming(String user, LocalDate from) throws Exception {
        for (JsonNode u : ok(send(user, get("/api/regulatory/comparison"), null)).get("upcoming")) {
            if (from.toString().equals(u.get("effectiveFrom").asText())) return u;
        }
        return null;
    }

    @Test
    void futureRuleWarnsNowAndBlocksFromTheEffectiveDate() throws Exception {
        LocalDate day = time.today().plusDays(40);
        applied(load(false, rule("RESTRICTED", "Fake Dated One", "2", null)));
        long m = material("RD-M1", "Fake Dated One");
        long fg = product("RD-FG1");
        // 100 g 里 1.5 g = 1.5%
        formula(fg, line(m, "0.0015")).andExpect(status().isOk());
        plm.approveFirst();

        // 预检：是新增的一版，和现行的比出变化，标明从哪天起
        JsonNode dry = load(true, rule("RESTRICTED", "Fake Dated One", "1", day));
        assertThat(dry.get("created").asInt()).isEqualTo(1);
        assertThat(dry.get("upcoming").asInt()).isEqualTo(1);
        assertThat(dry.get("changes").toString()).contains("浓度上限（" + day + " 起）").contains("2%").contains("1%");
        applied(load(false, rule("RESTRICTED", "Fake Dated One", "1", day)));
        assertThat(states("Fake Dated One")).isEqualTo(Map.of(1, "IN_FORCE", 2, "UPCOMING"));

        // 现在照旧按 2% 校验，不算不符合
        long other = product("RD-FG2");
        formula(other, line(m, "0.0018")).andExpect(status().isOk());
        JsonNode cmp = ok(send("qa1", get("/api/regulatory/comparison"), null));
        assertThat(cmp.get("violations").toString()).doesNotContain("RD-FG");
        // 提前核对：生效的和待签批的都列出来
        JsonNode u = upcoming("qa1", day);
        assertThat(u.get("daysLeft").asInt()).isEqualTo(40);
        assertThat(u.get("materials").toString()).contains("RD-M1").contains("上限 2%").contains("上限 1%");
        assertThat(u.get("issues").toString()).contains("RD-FG1").contains("生效中").contains("RD-FG2").contains("待签批").contains("超出限量 1%");
        assertThat(todos("qa1", "REG_UPCOMING", "RD-FG1")).singleElement().asString().contains(day.toString()).contains("1.5%");
        assertThat(todos("qa1", "REG_VIOLATION", "RD-FG1")).isEmpty();
        assertThat(ok(send("admin", get("/api/golive"), null)).toString()).contains("即将施行的法规");
        // 不能看配方的岗位只知道哪个成品有问题
        JsonNode sales = upcoming("sales1", day);
        assertThat(sales.get("materials")).isEmpty();
        assertThat(sales.get("issues").toString()).contains("RD-FG1").doesNotContain("RD-M1").doesNotContain("1.5");
        assertThat(todos("sales1", "REG_UPCOMING", "RD-FG1").toString()).doesNotContain("1.5%");

        // 到了施行日：不用操作，按新的一版拦，提前提醒变成不符合
        arrive("Fake Dated One", 2);
        assertThat(states("Fake Dated One")).isEqualTo(Map.of(1, "REPLACED", 2, "IN_FORCE"));
        formula(product("RD-FG3"), line(m, "0.0015")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("超出限量 1%")));
        assertThat(ok(send("qa1", get("/api/regulatory/comparison"), null)).get("violations").toString()).contains("RD-FG1");
        assertThat(todos("qa1", "REG_VIOLATION", "RD-FG1")).hasSize(1);
        assertThat(todos("qa1", "REG_UPCOMING", "RD-FG1")).isEmpty();

        // 被代替的不用停用；停用现行的一版，旧版不会又冒出来
        retire("Fake Dated One", 1).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("已被新版代替")));
        retire("Fake Dated One", 2).andExpect(status().isOk());
        assertThat(states("Fake Dated One")).isEqualTo(Map.of(1, "RETIRED", 2, "RETIRED"));
        formula(product("RD-FG4"), line(m, "0.03")).andExpect(status().isOk());
    }

    @Test
    void stagedDatesAreListedOnceAndCancellingKeepsTheCurrentRule() throws Exception {
        LocalDate first = time.today().plusDays(50);
        LocalDate second = time.today().plusDays(400);
        long a = material("RD-S1", "Fake Staged");
        long b = material("RD-S2", "Fake Staged Old Name");
        long fg = product("RD-SFG");
        formula(fg, line(a, "0.0006"), line(b, "0.0006")).andExpect(status().isOk());
        plm.approveFirst();
        // 目录里原来没有：第一步限用 1%（两种写法合计 1.2%），第二步禁用
        Map<String, Object> limit = rule("RESTRICTED", "Fake Staged", "1", first);
        limit.put("aliases", "Fake Staged Old Name");
        Map<String, Object> ban = rule("BANNED", "Fake Staged", null, second);
        ban.put("aliases", "Fake Staged Old Name");
        JsonNode dup = load(true, limit, new HashMap<>(limit));
        assertThat(dup.get("errors").toString()).contains("INCI 和施行日期在文件里重复");
        applied(load(false, limit, ban));
        assertThat(upcoming("qa1", first).get("issues").toString()).contains("浓度合计 1.2%").doesNotContain("禁用");
        assertThat(upcoming("qa1", second).get("issues").toString()).contains("禁用").doesNotContain("浓度合计");
        assertThat(todos("qa1", "REG_UPCOMING", "RD-SFG")).hasSize(2);

        // 现在补录现行的：不碰待施行的两版
        applied(load(false, rule("RESTRICTED", "Fake Staged", "5", null)));
        assertThat(states("Fake Staged")).containsValue("IN_FORCE").hasSize(3);
        assertThat(upcoming("qa1", first).get("materials").toString()).contains("上限 5%");
        // 同一施行日期再导入是修改那一版，不是再加一版
        limit.put("maxPct", new BigDecimal("3"));
        JsonNode again = applied(load(false, limit));
        assertThat(again.get("updated").asInt()).isEqualTo(1);
        assertThat(again.get("changes").toString()).contains("浓度上限（" + first + " 起）");
        assertThat(upcoming("qa1", first).get("issues").toString()).doesNotContain("RD-SFG");

        // 取消第二步，现行的照旧有效
        retire("Fake Staged", 2).andExpect(status().isOk());
        assertThat(upcoming("qa1", second)).isNull();
        assertThat(states("Fake Staged")).isEqualTo(Map.of(1, "UPCOMING", 2, "RETIRED", 3, "IN_FORCE"));
        retire("Fake Staged", 1).andExpect(status().isOk());
        retire("Fake Staged", 3).andExpect(status().isOk());
    }

    @Test
    void aliasesFollowTheirVersionAndFarDatesAreRejected() throws Exception {
        LocalDate day = time.today().plusDays(30);
        assertThat(load(true, rule("BANNED", "Fake Far", null, time.today().plusYears(6))).get("errors").toString()).contains("请核对年份");
        // 写了过去的施行日期就是现行的
        applied(load(false, rule("BANNED", "Fake Past", null, time.today().minusYears(1))));
        assertThat(states("Fake Past")).isEqualTo(Map.of(1, "IN_FORCE"));
        retire("Fake Past", 1).andExpect(status().isOk());

        Map<String, Object> now = rule("BANNED", "Fake Group", null, null);
        now.put("aliases", "Fake Moved");
        applied(load(false, now));
        long m = material("RD-A1", "Fake Moved");
        // 待施行的一版不能抢别的物质现在的别名，除非同一个文件里那种物质也有去掉它的新版
        Map<String, Object> taker = rule("RESTRICTED", "Fake Taker", "4", day);
        taker.put("aliases", "Fake Moved");
        assertThat(load(true, taker).get("errors").toString()).contains("另一条的别名");
        applied(load(false, rule("BANNED", "Fake Group", null, day), taker));
        formula(product("RD-AFG1"), line(m, "0.001")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("禁用")));
        assertThat(upcoming("qa1", day).get("materials").toString()).contains("RD-A1").contains("\"from\":\"禁用\"").contains("上限 4%");
        arrive("Fake Group", 2);
        arrive("Fake Taker", 1);
        // 旧版的别名跟着旧版失效
        formula(product("RD-AFG2"), line(m, "0.001")).andExpect(status().isOk());
        formula(product("RD-AFG3"), line(m, "0.005")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("超出限量 4%")));
        // 被代替的旧版不再占着别名
        assertThat(load(true, taker).get("errors")).isEmpty();
        // 现行的一版改了施行日期，旧版也不会又冒出来
        applied(load(false, rule("RESTRICTED", "Fake Group", "1", time.today().minusYears(2))));
        assertThat(states("Fake Group")).isEqualTo(Map.of(1, "RETIRED", 2, "IN_FORCE"));
    }
}
