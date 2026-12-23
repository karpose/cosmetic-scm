package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 在库成品定期检查（检查要点委托生产版第 20 项第 3 点）：逐批登记，异常转偏差，到期进总览。会改示例数据，用单独的库。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-stock-check;MODE=MySQL;DB_CLOSE_DELAY=-1")
class StockCheckTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static final String URL = "/api/stock-checks";

    @Autowired com.cosmetic.scm.storage.StockCheckFacts facts;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;

    private String login(String u, String p) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", u, "password", p)))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("token").asText();
    }

    private ResultActions call(String t, String url, Object body) throws Exception {
        return mvc.perform(post(url).header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private JsonNode ok(ResultActions r) throws Exception {
        return json.readTree(r.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode read(String t, String url) throws Exception {
        return ok(mvc.perform(get(url).header("Authorization", "Bearer " + t)));
    }

    private Long checkId;

    /** 同一时间只能有一份进行中的自查：建一次，之后每次重新读核对结果。 */
    private Map<Integer, JsonNode> evidence(String qa) throws Exception {
        LocalDate today = time.today();
        if (checkId == null) {
            checkId = ok(call(qa, "/api/qms/self-checks", Map.of("periodFrom", today.minusDays(30).toString(), "periodTo", today.toString())))
                    .get("check").get("id").asLong();
        }
        Map<Integer, JsonNode> byNo = new HashMap<>();
        read(qa, "/api/qms/self-checks/" + checkId + "/evidence").forEach(e -> byNo.put(e.get("itemNo").asInt(), e));
        return byNo;
    }

    private Map<String, Object> req(long wh, LocalDate on, JsonNode batches, long badBatch, String note) {
        List<Map<String, Object>> lines = new ArrayList<>();
        batches.forEach(b -> {
            Map<String, Object> l = new HashMap<>();
            l.put("batchId", b.get("batchId").asLong());
            l.put("abnormal", b.get("batchId").asLong() == badBatch);
            l.put("note", b.get("batchId").asLong() == badBatch ? note : null);
            lines.add(l);
        });
        return Map.of("warehouseId", wh, "checkedOn", on.toString(), "lines", lines);
    }

    @Test
    void warehouseChecksFinishedGoodsPeriodically() throws Exception {
        String qa = login("qa1", PWD);
        String qso = login("qso1", PWD);
        String sales = login("sales1", PWD);
        LocalDate today = time.today();

        // 示例：华东主仓今天查过，都正常
        JsonNode ov = read(qa, URL);
        assertThat(ov.get("intervalMonths").asInt()).isEqualTo(3);
        JsonNode demo = ov.get("checks").get(0);
        long main = demo.get("warehouseId").asLong();
        assertThat(demo.get("abnormal").asInt()).isZero();
        JsonNode batches = read(qa, URL + "/warehouses/" + main + "/batches");
        assertThat(batches.size()).isGreaterThan(1);
        batches.forEach(b -> assertThat(b.get("itemCode").asText()).startsWith("FG-"));
        long b1 = -1;
        for (JsonNode b : batches) {
            if ("已放行".equals(b.get("statusLabel").asText())) {
                b1 = b.get("batchId").asLong();
            }
        }
        LocalDate yesterday = today.minusDays(1);

        // 权限、日期、重复、漏批次、异常没写说明
        call(sales, URL, req(main, yesterday, batches, -1, null)).andExpect(status().isForbidden());
        call(qa, URL, req(main, today, batches, -1, null)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("已经登记过")));
        call(qa, URL, req(main, today.plusDays(1), batches, -1, null)).andExpect(status().isBadRequest());
        call(qa, URL, req(main, today.minusDays(8), batches, -1, null)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("最近 7 天")));
        call(qa, URL, Map.of("warehouseId", main, "checkedOn", yesterday.toString(), "lines", List.of(Map.of("batchId", b1, "abnormal", false))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("没有登记")));
        call(qa, URL, req(main, yesterday, batches, b1, " ")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("写明异常情况")));

        // 异常：生成重大偏差挂到批次，批次还能出库时进总览；自查第 20 项列出
        JsonNode bad = ok(call(qa, URL, req(main, yesterday, batches, b1, "瓶口渗漏，已隔离")));
        assertThat(bad.get("abnormal").asInt()).isEqualTo(1);
        String dev = bad.get("deviationNos").get(0).asText();
        assertThat(read(qso, "/api/dashboard").get("todos").toString()).contains("在库检查异常的批次还能出库");
        assertThat(evidence(qa).get(20).get("details").toString()).contains("瓶口渗漏").contains(dev);
        // 同一批次再查出异常，偏差没关的并入同一份
        JsonNode again = ok(call(qa, URL, req(main, today.minusDays(2), batches, b1, "仍有渗漏")));
        assertThat(again.get("deviationNos").get(0).asText()).isEqualTo(dev);

        // 作废：只给质量部门，偏差不自动关；作废后同一天可以重新登记
        long id = bad.get("id").asLong();
        call(sales, URL + "/" + id + "/void", Map.of("reason", "录错")).andExpect(status().isForbidden());
        ok(call(qa, URL + "/" + id + "/void", Map.of("reason", "录错仓库")));
        call(qa, URL + "/" + id + "/void", Map.of("reason", "录错仓库")).andExpect(status().isBadRequest());

        // 过期由系统判定，要写处理安排
        jdbc.update("update batch set exp_date = ? where id = ?", today.minusDays(10), b1);
        call(qa, URL, req(main, yesterday, batches, -1, null)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("过期")));
        List<Map<String, Object>> lines = new ArrayList<>();
        for (JsonNode b : batches) {
            Map<String, Object> l = new HashMap<>(Map.of("batchId", b.get("batchId").asLong(), "abnormal", false));
            if (b.get("batchId").asLong() == b1) {
                l.put("note", "已隔离，申请报废");
            }
            lines.add(l);
        }
        JsonNode exp = ok(call(qa, URL, Map.of("warehouseId", main, "checkedOn", yesterday.toString(), "lines", lines)));
        assertThat(exp.get("expired").asInt()).isEqualTo(1);
        assertThat(exp.get("deviationNos").size()).isZero();

        // 到期：没检查过的按最早入账日起算，超过周期算到期
        assertThat(facts.states(today)).noneMatch(s -> s.warehouseId() == main && s.due());
        assertThat(facts.states(today.plusMonths(3))).anyMatch(s -> s.warehouseId() == main && s.due());
        assertThat(facts.states(today)).noneMatch(s -> s.kindLabel().contains("寄存"));

        mvc.perform(get("/api/reports/stock-checks").header("Authorization", "Bearer " + qa)).andExpect(status().isOk());
    }
}
