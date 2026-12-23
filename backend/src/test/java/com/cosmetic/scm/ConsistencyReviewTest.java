package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.ConsistencyItem;
import com.cosmetic.scm.plm.ConsistencyChecks;
import com.cosmetic.scm.qms.GmpEvidenceService;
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
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 生产一致性审核（主体责任规定第十七条）。会改备案和审核日期，用单独的库。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-consistency;MODE=MySQL;DB_CLOSE_DELAY=-1")
class ConsistencyReviewTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static final String URL = "/api/plm/consistency-reviews";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;
    @Autowired JdbcTemplate jdbc;
    @Autowired GmpEvidenceService evidence;
    @Autowired ConsistencyChecks checks;

    private String login(String u) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", u, "password", PWD)))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("token").asText();
    }

    private ResultActions call(String t, String url, Object body) throws Exception {
        return mvc.perform(post(url).header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private void rejected(ResultActions r, String message) throws Exception {
        r.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString(message)));
    }

    private JsonNode ok(ResultActions r) throws Exception {
        return json.readTree(r.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode read(String t, String url) throws Exception {
        return ok(mvc.perform(get(url).header("Authorization", "Bearer " + t)));
    }

    private long id(String table, String code) {
        return jdbc.queryForObject("select id from " + table + " where code = ?", Long.class, code);
    }

    /** 指定的项目不一致，其余一致。 */
    private static Map<String, Object> review(String password, String measures, ConsistencyItem... bad) {
        List<ConsistencyItem> wrong = List.of(bad);
        Map<String, Object> m = new HashMap<>();
        m.put("items", Arrays.stream(ConsistencyItem.values()).map(i -> wrong.contains(i)
                ? Map.<String, Object>of("item", i.name(), "conform", false, "note", i.getLabel() + "对不上") : Map.<String, Object>of("item", i.name(), "conform", true)).toList());
        m.put("conclusion", "审核意见");
        m.put("measures", measures);
        m.put("password", password);
        return m;
    }

    private JsonNode pair(String t, long fg, long factory) throws Exception {
        for (JsonNode p : read(t, URL).get("pairs")) {
            if (p.get("fgItemId").asLong() == fg && p.get("factoryId").asLong() == factory) {
                return p;
            }
        }
        throw new AssertionError("没有这个组合");
    }

    private String todos(String t) throws Exception {
        return read(t, "/api/dashboard").get("todos").toString();
    }

    private GmpEvidenceService.Evidence item4() {
        return evidence.evidence(time.today().minusDays(5), time.today()).stream().filter(e -> e.itemNo() == 4).findFirst().orElseThrow();
    }

    @Test
    void reviewBeforeFirstProductionThenGateAndReminders() throws Exception {
        String qa = login("qa1");
        String prod = login("prod1");
        String qso = login("qso1");
        long serum = id("item", "FG-SER-001");
        long cream = id("item", "FG-CRM-002");
        long oem = id("partner", "OEM-A3");
        long own = jdbc.queryForObject("select factory_id from mfg_order where fg_item_id = ? and status = 'PLANNED'", Long.class, cream);

        // 示例数据：精华液在禾川投产前审核过；面霜在自有工厂有待投产的单，没审核过
        assertThat(pair(qa, serum, oem).get("state").asText()).isEqualTo("OK");
        assertThat(item4().details()).noneMatch(d -> d.contains("一致性"));
        assertThat(pair(qa, cream, own).get("state").asText()).isEqualTo("NONE");
        assertThat(todos(qa)).contains("生产一致性要审核").contains("首次生产前要审核");

        Map<String, Object> body = Map.of("fgItemId", cream, "factoryId", own, "processBasis", "面霜工艺规程 第 1 版");
        call(login("sales1"), URL, body).andExpect(status().isForbidden());
        rejected(call(qa, URL, Map.of("fgItemId", cream, "factoryId", own, "processBasis", " ")), "工艺规程");
        rejected(call(qa, URL, Map.of("fgItemId", cream, "factoryId", id("partner", "CUS-JD"), "processBasis", "x")), "不是生产方");
        JsonNode r = ok(call(prod, URL, body));
        assertThat(r.get("kind").asText()).isEqualTo("FIRST");
        String one = URL + "/" + r.get("id").asLong();
        rejected(call(qa, URL, body), "已经有一份待审核");
        assertThat(todos(qso)).contains("生产一致性待审核").doesNotContain("首次生产前要审核");
        assertThat(read(qso, one + "/facts").toString()).contains("面霜工艺规程 第 1 版").contains("产品执行的标准");

        // 只有质量安全负责人能审核；漏项、没写哪里不一致、没写措施、密码不对都不行
        call(qa, one + "/review", review(PWD, null)).andExpect(status().isForbidden());
        rejected(call(qso, one + "/review", review("wrong", null)), "签批密码不正确");
        rejected(call(qso, one + "/review", Map.of("items", List.of(Map.of("item", "FORMULA", "conform", true)), "password", PWD)), "还有项目没审核");
        rejected(call(qso, one + "/review", review(PWD, " ", ConsistencyItem.LABEL)), "风险控制措施");

        // 不一致：生成重大偏差，不管开关都不能发料
        JsonNode failed = ok(call(qso, one + "/review", review(PWD, "暂停投产，旧标签隔离", ConsistencyItem.LABEL)));
        assertThat(failed.get("status").asText()).isEqualTo("FAILED");
        assertThat(jdbc.queryForMap("select level, status, description from deviation where deviation_no = ?", failed.get("deviationNo").asText()))
                .containsEntry("LEVEL", "MAJOR").containsEntry("STATUS", "OPEN").extractingByKey("DESCRIPTION").asString().contains("产品标签对不上").contains("旧标签隔离");
        rejected(call(qso, one + "/review", review(PWD, null)), "不能审核");
        long mo = jdbc.queryForObject("select id from mfg_order where fg_item_id = ? and status = 'PLANNED'", Long.class, cream);
        rejected(call(prod, "/api/mfg-orders/" + mo + "/issue", Map.of()), "结论是不一致");
        assertThat(todos(qa)).contains("生产与备案资料不一致");

        // 重新审核：送审人不能审核；送审后备案变了要撤回重送
        long second = ok(call(qso, URL, body)).get("id").asLong();
        rejected(call(qso, URL + "/" + second + "/review", review(PWD, null)), "不能是送审的人");
        call(prod, URL + "/" + second + "/withdraw", Map.of("reason", "不是我送的")).andExpect(status().isBadRequest());
        ok(call(qa, URL + "/" + second + "/withdraw", Map.of("reason", "换人送审")));
        assertThat(pair(qa, cream, own).get("state").asText()).isEqualTo("FAILED");
        long third = ok(call(qa, URL, body)).get("id").asLong();
        jdbc.update("insert into product_filing (fg_item_id, filing_type, filing_no, status, created_by, created_at) select fg_item_id, filing_type, filing_no, 'FILED', created_by, created_at"
                + " from product_filing where fg_item_id = ? and status = 'FILED'", cream);
        rejected(call(qso, URL + "/" + third + "/review", review(PWD, null)), "送审后注册备案变了");
        ok(call(qa, URL + "/" + third + "/withdraw", Map.of("reason", "备案变了")));
        long fourth = ok(call(qa, URL, body)).get("id").asLong();
        assertThat(ok(call(qso, URL + "/" + fourth + "/review", review(PWD, null))).get("status").asText()).isEqualTo("PASSED");
        assertThat(pair(qa, cream, own).get("state").asText()).isEqualTo("OK");

        // 精华液备案又变了：默认只提醒并写进发料审计，开关打开后不能发料
        jdbc.update("update product_filing set status = 'FILED' where fg_item_id = ? and status = 'SUBMITTED'", serum);
        assertThat(pair(qa, serum, oem).get("state").asText()).isEqualTo("CHANGED");
        long planned = ok(call(prod, "/api/mfg-orders", Map.of("factoryId", oem, "fgItemId", serum, "plannedQty", 10))).get("id").asLong();
        ReflectionTestUtils.setField(checks, "requireForIssue", true);
        try {
            rejected(call(prod, "/api/mfg-orders/" + planned + "/issue", Map.of()), "注册备案变了");
        } finally {
            ReflectionTestUtils.setField(checks, "requireForIssue", false);
        }
        String moNo = ok(call(prod, "/api/mfg-orders/" + planned + "/issue", Map.of())).get("moNo").asText();
        assertThat(jdbc.queryForObject("select detail from audit_log where action = '生产发料' and target = ?", String.class, moNo)).contains("一致性审核后注册备案变了");

        // 自查：审核晚于首次投产、超过周期
        jdbc.update("update consistency_review set reviewed_at = ? where fg_item_id = ?", time.now().plusMinutes(1), serum);
        assertThat(item4().level()).isEqualTo("WARN");
        assertThat(checksProblems()).anyMatch(d -> d.contains("前没有审核通过的生产一致性审核"));
        jdbc.update("update consistency_review set reviewed_at = ? where fg_item_id = ?", time.now().minusMonths(13), serum);
        assertThat(checksProblems()).anyMatch(d -> d.contains("超过 12 个月没有回顾"));
        jdbc.update("delete from consistency_review_item where review_id in (select id from consistency_review where fg_item_id = ?)", serum);
        jdbc.update("delete from consistency_review where fg_item_id = ?", serum);
        assertThat(checksProblems()).anyMatch(d -> d.contains("没有生产一致性审核记录"));
        // 已经投产的，送审算回顾
        assertThat(ok(call(qa, URL, Map.of("fgItemId", serum, "factoryId", oem, "processBasis", "x"))).get("kind").asText()).isEqualTo("PERIODIC");

        mvc.perform(get("/api/reports/consistency-reviews").header("Authorization", "Bearer " + qa)).andExpect(status().isOk());
    }

    private List<String> checksProblems() {
        return item4().details();
    }
}
