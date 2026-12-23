package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 部门落实质量安全责任制的定期评估（主体责任规定第十二条）：现任逐个部门评估，报告法定代表人签收。会改任职档案，用单独的库。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-dept-assessment;MODE=MySQL;DB_CLOSE_DELAY=-1")
class DeptAssessmentTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static final String ADMIN_PWD = "Admin@123456";
    private static final String URL = "/api/qso/dept-assessments";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;
    @Autowired JdbcTemplate jdbc;

    private String login(String u, String p) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", u, "password", p)))).andExpect(status().isOk())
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

    private void upload(String t, String ownerType, long id) throws Exception {
        mvc.perform(multipart("/api/attachments").file(new MockMultipartFile("file", "签字件.pdf", "application/pdf", "%PDF-1.4 x".getBytes(StandardCharsets.UTF_8)))
                .param("ownerType", ownerType).param("ownerId", String.valueOf(id)).header("Authorization", "Bearer " + t)).andExpect(status().isOk());
    }

    private String todos(String t) throws Exception {
        return read(t, "/api/dashboard").get("todos").toString();
    }

    private Map<String, Object> body(JsonNode depts, LocalDate from, LocalDate to, String password) {
        List<Map<String, Object>> lines = new ArrayList<>();
        depts.forEach(d -> lines.add(new HashMap<>(Map.of("departmentId", d.get("id").asLong(), "result", "DONE", "risks", "无"))));
        return new HashMap<>(Map.of("periodFrom", from.toString(), "periodTo", to.toString(), "assessedOn", to.toString(), "summary", "各部门职责清楚", "lines", lines, "password", password));
    }

    private JsonNode item3(String qa) throws Exception {
        LocalDate today = time.today();
        long id = ok(call(qa, "/api/qms/self-checks", Map.of("periodFrom", today.minusMonths(1).toString(), "periodTo", today.toString()))).get("check").get("id").asLong();
        JsonNode found = null;
        for (JsonNode e : read(qa, "/api/qms/self-checks/" + id + "/evidence")) {
            if (e.get("itemNo").asInt() == 3) {
                found = e;
            }
        }
        ok(call(qa, "/api/qms/self-checks/" + id + "/cancel", Map.of("note", "测试用，作废")));
        return found;
    }

    @Test
    @SuppressWarnings("unchecked")
    void qsoAssessesEveryDepartmentAndTheLegalRepresentativeReceives() throws Exception {
        String admin = login("admin", ADMIN_PWD);
        String qso = login("qso1", PWD);
        String qa = login("qa1", PWD);
        String viewer = login("viewer1", PWD);
        LocalDate today = time.today();
        LocalDate from = today.minusYears(1);

        JsonNode depts = read(qa, URL).get("departments");
        assertThat(depts.size()).isGreaterThan(1);
        assertThat(read(qa, URL).get("check").get("due").isNull()).isTrue();
        rejected(call(qso, URL, body(depts, from, today, PWD)), "还没有生效的质量安全负责人任职");
        long appointment = ok(call(admin, "/api/qso/appointments", Map.of("username", "qso1", "personName", "张质量", "majorField", "CHEMISTRY", "yearsExperience", 8,
                "appointedOn", today.minusYears(2).toString()))).get("id").asLong();
        upload(admin, "QSO_APPOINTMENT", appointment);
        ok(call(admin, "/api/qso/appointments/" + appointment + "/activate", Map.of("password", ADMIN_PWD)));
        assertThat(todos(qso)).doesNotContain("DEPT_ASSESSMENT_DUE");
        jdbc.update("update qso_appointment set activated_at = ? where id = ?", today.minusMonths(13).atStartOfDay(), appointment);
        assertThat(todos(qso)).contains("DEPT_ASSESSMENT_DUE").contains("部门责任制评估已逾期");
        assertThat(item3(qa).get("details").toString()).contains("还没有评估过各部门");

        // 每个部门都要评估；没有完全落实的要写整改措施；只有现任能提交
        call(qa, URL, body(depts, from, today, PWD)).andExpect(status().isForbidden());
        Map<String, Object> req = body(depts, from, today, PWD);
        List<Map<String, Object>> lines = (List<Map<String, Object>>) req.get("lines");
        Map<String, Object> dropped = lines.remove(0);
        rejected(call(qso, URL, req), "还没有评估");
        lines.add(0, dropped);
        dropped.put("result", "PARTIAL");
        rejected(call(qso, URL, req), "请写明整改措施");
        dropped.put("measures", "下月底前补齐岗位职责培训");
        dropped.put("risks", " ");
        rejected(call(qso, URL, req), "没有的写“无”");
        dropped.put("risks", "新人不熟悉放行要求");
        rejected(call(qso, URL, body(depts, today, from, PWD)), "不能晚于结束日期");
        JsonNode a = ok(call(qso, URL, req));
        long id = a.get("id").asLong();
        assertThat(a.get("lines").size()).isEqualTo(depts.size());
        assertThat(a.get("unfinished").asInt()).isEqualTo(1);
        rejected(call(qso, URL, req), "已有一份有效评估");
        assertThat(todos(qso)).doesNotContain("DEPT_ASSESSMENT_DUE").contains("DEPT_ASSESSMENT_RECEIPT").doesNotContain("新人不熟悉");
        assertThat(item3(qa).get("details").toString()).contains("还没有法定代表人签收").doesNotContain("新人不熟悉");

        // 只给管理层和质量部看
        String[] restricted = {URL, URL + "/" + id, "/api/attachments?ownerType=DEPT_ASSESSMENT&ownerId=" + id};
        for (String url : restricted) {
            mvc.perform(get(url).header("Authorization", "Bearer " + viewer)).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/reports/dept-assessments").header("Authorization", "Bearer " + viewer)).andExpect(status().is4xxClientError());

        // 纸质签收要扫描件；作废后可以重新提交，由关联了账号的法定代表人在系统里签收
        Map<String, Object> paper = Map.of("receivedOn", today.toString(), "byProxy", false);
        call(qa, URL + "/" + id + "/receipt", paper).andExpect(status().isForbidden());
        rejected(call(admin, URL + "/" + id + "/receipt", paper), "扫描件");
        upload(qso, "DEPT_ASSESSMENT", id);
        assertThat(ok(call(admin, URL + "/" + id + "/receipt", paper)).get("state").asText()).isEqualTo("RECEIVED");
        assertThat(item3(qa).get("details").toString()).contains("最近一次部门责任制评估").doesNotContain("还没有法定代表人签收");
        ok(call(qso, URL + "/" + id + "/void", Map.of("reason", "漏写一项风险")));
        rejected(call(qso, URL + "/" + id + "/void", Map.of("reason", "再作废")), "已作废");
        long id2 = ok(call(qso, URL, req)).get("id").asLong();
        rejected(call(qso, URL + "/" + id2 + "/sign", Map.of("password", PWD)), "只有在任的法定代表人");
        ok(call(admin, "/api/org/legal-reps", Map.of("title", "LEGAL_REP", "personName", "李总", "username", "viewer1", "appointedOn", today.toString(), "password", ADMIN_PWD)));
        assertThat(ok(call(viewer, URL + "/" + id2 + "/sign", Map.of("password", PWD))).get("receiverName").asText()).isEqualTo("李总");
        mvc.perform(get("/api/reports/dept-assessments").header("Authorization", "Bearer " + qa)).andExpect(status().isOk());
    }
}
