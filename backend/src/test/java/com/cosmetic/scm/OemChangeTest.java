package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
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

/** 受托厂条件变化的评估（检查要点委托生产版第 10 项）。停止委托会挡住别的用例下单，用单独的库。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-oem-change;MODE=MySQL;DB_CLOSE_DELAY=-1")
class OemChangeTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;

    private long selfCheckId;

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

    private long idOf(String t, String url, String code) throws Exception {
        for (JsonNode n : read(t, url)) {
            if (code.equals(n.get("code").asText())) {
                return n.get("id").asLong();
            }
        }
        throw new AssertionError(code);
    }

    private static Map<String, Object> capa(LocalDate due) {
        return Map.of("actionType", "CORRECTIVE", "description", "受托方修订灌装 SOP 并培训", "owner", "qa1", "dueDate", due.toString());
    }

    private String todos(String t) throws Exception {
        return read(t, "/api/dashboard").get("todos").toString();
    }

    /** 受托厂条件变化的评估（检查要点第 10 项）：停止委托后不能下单、不能首次发料，恢复后可以。 */
    @Test
    void factoryChangesAreAssessedAndAStopBlocksNewOrders() throws Exception {
        String admin = login("admin");
        String prod = login("prod1");
        String qa = login("qa1");
        String qso = login("qso1");
        String url = "/api/oem-changes";
        LocalDate today = time.today();
        JsonNode demo = read(prod, url).get("changes").get(0);
        long id = demo.get("id").asLong();
        long factory = demo.get("factoryId").asLong();
        assertThat(demo.get("openOrders").size()).isPositive();
        assertThat(todos(qso)).contains("OEM_CHANGE_ASSESS").doesNotContain("OEM_STOPPED_ORDERS");
        assertThat(evidenceOf10(qso).get("summary").asText()).contains("要注意");

        call(login("sales1"), url, change(factory, today)).andExpect(status().isForbidden());
        call(qa, url, change(idOf(admin, "/api/partners", "OWN-01"), today)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("不是受托生产企业")));
        call(qa, url, change(factory, today.plusDays(1))).andExpect(status().isBadRequest());
        call(qa, url + "/" + id + "/assess", assess("SATISFIED")).andExpect(status().isForbidden());
        call(qso, url + "/" + id + "/assess", assess("PENDING")).andExpect(status().isBadRequest());
        call(qso, url + "/" + id + "/assess", assess("CONDITIONAL")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("整改措施")));
        call(qso, url + "/" + id + "/assess", assess("STOPPED")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("在做的委托单")));

        Map<String, Object> conditional = assess("CONDITIONAL");
        conditional.put("capa", capa(today.plusDays(20)));
        JsonNode done = ok(call(qso, url + "/" + id + "/assess", conditional));
        assertThat(done.get("status").asText()).isEqualTo("CONDITIONAL");
        assertThat(done.get("capaNo").asText()).isNotBlank();
        call(qso, url + "/" + id + "/assess", assess("SATISFIED")).andExpect(status().isBadRequest());

        // 自己登记的不能自己评估；登记错的可以撤回
        long own = ok(call(qso, url, change(factory, today))).get("id").asLong();
        call(qso, url + "/" + own + "/assess", assess("SATISFIED")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("不能是登记人")));
        ok(call(qa, url + "/" + own + "/cancel", Map.of("reason", "重复登记")));

        // 下一张没发料的单，再停止委托
        JsonNode source = null;
        for (JsonNode m : read(prod, "/api/mfg-orders")) {
            if (m.get("factoryId").asLong() == factory) {
                source = m;
            }
        }
        Map<String, Object> order = Map.of("factoryId", factory, "fgItemId", source.get("fgItemId").asLong(), "plannedQty", 100,
                "plannedDate", today.plusDays(10).toString());
        long planned = ok(call(prod, "/api/mfg-orders", order)).get("id").asLong();
        long stop = ok(call(qa, url, change(factory, today))).get("id").asLong();
        Map<String, Object> stopped = assess("STOPPED");
        stopped.put("ordersPlan", "已发料的做完，没发料的取消");
        stopped.put("replacement", "转自有工厂");
        ok(call(qso, url + "/" + stop + "/assess", stopped));
        call(prod, "/api/mfg-orders", order).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("已停止委托，不能下委托单")));
        call(prod, "/api/mfg-orders/" + planned + "/issue", Map.of()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("已停止委托，不能发料")));
        assertThat(todos(prod)).contains("OEM_STOPPED_ORDERS");
        assertThat(evidenceOf10(qso).toString()).contains("已停止委托，还有没完成的委托单");

        call(qa, url + "/" + stop + "/resume", Map.of("note", "x", "password", PWD)).andExpect(status().isForbidden());
        ok(call(qso, url + "/" + stop + "/resume", Map.of("note", "现场复核整改完成", "password", PWD)));
        ok(call(prod, "/api/mfg-orders", order));
        assertThat(todos(prod)).doesNotContain("OEM_STOPPED_ORDERS");
        mvc.perform(get("/api/reports/oem-changes").header("Authorization", "Bearer " + qa)).andExpect(status().isOk());
    }

    private JsonNode evidenceOf10(String t) throws Exception {
        if (selfCheckId == 0) {
            LocalDate today = time.today();
            selfCheckId = ok(call(t, "/api/qms/self-checks", Map.of("periodFrom", today.minusDays(30).toString(), "periodTo", today.toString())))
                    .get("check").get("id").asLong();
        }
        for (JsonNode e : read(t, "/api/qms/self-checks/" + selfCheckId + "/evidence")) {
            if (e.get("itemNo").asInt() == 10) {
                return e;
            }
        }
        throw new AssertionError("第 10 项");
    }

    private static Map<String, Object> change(long factory, LocalDate day) {
        return Map.of("factoryId", factory, "types", List.of("CAPACITY", "PERSONNEL"), "source", "FACTORY_NOTICE", "foundOn", day.toString(), "description", "关键人员离职");
    }

    private static Map<String, Object> assess(String result) {
        return new HashMap<>(Map.of("result", result, "opinion", "核对了许可证和现场", "password", PWD));
    }
}
