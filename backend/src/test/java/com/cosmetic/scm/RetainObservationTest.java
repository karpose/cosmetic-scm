package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.qms.GmpEvidenceService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 留样定期观察（检查要点委托生产版序号 16 第 3、4 点，GMP 第十八条、第五十六条）。会改留样日期、生成偏差，用单独的库。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-retain-observe;MODE=MySQL;DB_CLOSE_DELAY=-1")
class RetainObservationTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static final String OBSERVE = "/api/qms/retain-observations";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;
    @Autowired GmpEvidenceService evidence;
    @Autowired JdbcTemplate jdbc;

    private String login(String u) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", u, "password", u.equals("admin") ? "Admin@123456" : PWD)))).andExpect(status().isOk())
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

    private List<JsonNode> held(String t) throws Exception {
        List<JsonNode> out = new java.util.ArrayList<>();
        read(t, "/api/qms/retains").forEach(n -> {
            if ("HELD".equals(n.get("status").asText())) {
                out.add(n);
            }
        });
        return out;
    }

    private JsonNode sample(String t, long id) throws Exception {
        for (JsonNode n : read(t, "/api/qms/retains")) {
            if (n.get("id").asLong() == id) {
                return n;
            }
        }
        throw new AssertionError(id);
    }

    private Map<String, Object> req(LocalDate on, List<String> checks, Object... entries) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("observedOn", on.toString());
        m.put("checks", checks);
        m.put("entries", List.of(entries));
        return m;
    }

    private Map<String, Object> entry(long sampleId, String result, String note) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sampleId", sampleId);
        m.put("result", result);
        m.put("note", note);
        return m;
    }

    private GmpEvidenceService.Evidence item16() {
        LocalDate today = time.today();
        return evidence.evidence(today.minusDays(30), today).stream().filter(e -> e.itemNo() == 16).findFirst().orElseThrow();
    }

    @Test
    void observeAbnormalVoidOverdueTodoSelfCheckAndExport() throws Exception {
        String qa = login("qa1");
        String qso = login("qso1");
        String sales = login("sales1");
        LocalDate today = time.today();

        // 示例：两份在库留样今天观察过，按期
        List<JsonNode> held = held(qa);
        assertThat(held).hasSize(2);
        for (JsonNode n : held) {
            assertThat(n.get("observe").get("lastObservedOn").asText()).isEqualTo(today.toString());
            assertThat(n.get("observe").get("state").asText()).isEqualTo("OK");
            assertThat(n.get("observations")).hasSize(1);
            assertThat(n.get("observations").get(0).get("checksLabel").asText()).isEqualTo("外观性状、色泽、气味、包装密封");
        }
        JsonNode options = read(qa, "/api/qms/retain-observation-options");
        assertThat(options.get("intervalMonths").asInt()).isEqualTo(6);
        assertThat(options.get("checks")).hasSize(5);
        long s1 = held.get(0).get("id").asLong();
        long s2 = held.get(1).get("id").asLong();
        String b1 = held.get(0).get("batchNo").asText();
        assertThat(item16().summary()).contains("期间内观察 2 次，没有异常").contains("在库留样都按期观察了");

        // 只有质量部门能登记；同一天不能重复；异常要写情况；不能晚于今天；同一份留样只能一行；要勾观察项目
        call(sales, OBSERVE, req(today, List.of("APPEARANCE"), entry(s1, "NORMAL", null))).andExpect(status().isForbidden());
        call(qa, OBSERVE, req(today, List.of("APPEARANCE"), entry(s1, "NORMAL", null))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("已经登记过观察")));
        call(qa, OBSERVE, req(today.plusDays(1), List.of("APPEARANCE"), entry(s1, "NORMAL", null))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("不能晚于今天")));
        call(qa, OBSERVE, req(today.minusDays(1), List.of("APPEARANCE"), entry(s1, "NORMAL", null), entry(s1, "NORMAL", null)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("只能填一行")));
        call(qa, OBSERVE, req(today.minusDays(1), List.of(), entry(s1, "NORMAL", null))).andExpect(status().isBadRequest());

        // 把第一份留样挪到 8 个月前留样、删掉观察记录：逾期，进总览和自查
        jdbc.update("delete from retain_observation where sample_id = ?", s1);
        jdbc.update("update retain_sample set created_at = ? where id = ?", today.minusMonths(8).atTime(10, 0), s1);
        JsonNode overdue = sample(qa, s1);
        assertThat(overdue.get("observe").get("state").asText()).isEqualTo("OVERDUE");
        assertThat(overdue.get("observe").get("nextDue").asText()).isEqualTo(today.minusMonths(2).toString());
        String todos = read(qa, "/api/dashboard").get("todos").toString();
        assertThat(todos).contains("RETAIN_OBSERVE").contains("留样观察逾期").contains(b1);
        GmpEvidenceService.Evidence e16 = item16();
        assertThat(e16.level()).isEqualTo("WARN");
        assertThat(e16.summary()).contains("1 份在库留样观察逾期");
        assertThat(e16.details()).anyMatch(x -> x.startsWith(b1 + "：留样观察应在"));

        call(qa, OBSERVE, req(today, List.of("APPEARANCE"), entry(s1, "ABNORMAL", " "))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("写明异常情况")));
        // 观察日期不能早于留样日
        call(qa, OBSERVE, req(today.minusMonths(9), List.of("APPEARANCE"), entry(s1, "NORMAL", null))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("不能早于留样日")));

        // 使用期限内异常：生成重大偏差挂到批次，同时登记的另一份正常
        jdbc.update("delete from retain_observation where sample_id = ?", s2);
        JsonNode r = ok(call(qa, OBSERVE, req(today, List.of("APPEARANCE", "ODOR"), entry(s1, "ABNORMAL", "轻微分层"), entry(s2, "NORMAL", null))));
        assertThat(r.get("count").asInt()).isEqualTo(2);
        assertThat(r.get("abnormal").asInt()).isEqualTo(1);
        String devNo = r.get("deviationNos").get(0).asText();
        JsonNode dev = null;
        for (JsonNode d : read(qa, "/api/qms/deviations")) {
            if (devNo.equals(d.get("deviationNo").asText())) {
                dev = d;
            }
        }
        assertThat(dev).isNotNull();
        assertThat(dev.get("level").asText()).isEqualTo("MAJOR");
        assertThat(dev.get("batchNo").asText()).isEqualTo(b1);
        assertThat(dev.get("description").asText()).contains("轻微分层").contains("召回");
        assertThat(sample(qa, s1).get("observe").get("state").asText()).isEqualTo("OK");

        // 再次异常（补录昨天的）：偏差没关的并入同一份
        JsonNode r2 = ok(call(qso, OBSERVE, req(today.minusDays(1), List.of("APPEARANCE"), entry(s1, "ABNORMAL", "昨天已见分层"))));
        assertThat(r2.get("deviationNos").get(0).asText()).isEqualTo(devNo);
        assertThat(item16().details()).anyMatch(x -> x.contains(devNo) && x.contains("还没关闭"));

        // 作废今天那条：同一天可以重新登记，偏差不自动关
        JsonNode today1 = sample(qa, s1).get("observations").get(0);
        assertThat(today1.get("observedOn").asText()).isEqualTo(today.toString());
        call(sales, "/api/qms/retains/" + s1 + "/observations/" + today1.get("id").asLong() + "/void", Map.of("reason", "录错")).andExpect(status().isForbidden());
        call(qa, "/api/qms/retains/" + s2 + "/observations/" + today1.get("id").asLong() + "/void", Map.of("reason", "录错")).andExpect(status().isNotFound());
        JsonNode voided = ok(call(qa, "/api/qms/retains/" + s1 + "/observations/" + today1.get("id").asLong() + "/void", Map.of("reason", "录错了批号")));
        assertThat(voided.get("voided").asBoolean()).isTrue();
        assertThat(voided.get("deviationOpen").asBoolean()).isTrue();
        call(qa, "/api/qms/retains/" + s1 + "/observations/" + today1.get("id").asLong() + "/void", Map.of("reason", "再作废")).andExpect(status().isBadRequest());
        ok(call(qa, OBSERVE, req(today, List.of("APPEARANCE"), entry(s1, "NORMAL", null))));
        assertThat(sample(qa, s1).get("observations")).hasSize(3);

        // 导出：含作废的
        mvc.perform(get("/api/reports/retain-observations").header("Authorization", "Bearer " + qa)).andExpect(status().isOk());
        mvc.perform(get("/api/reports/retains").header("Authorization", "Bearer " + qa)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from audit_log where action = '作废留样观察'", Long.class)).isEqualTo(1L);
    }
}
