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
import java.util.HashMap;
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

/** 质量安全负责人向法定代表人的书面报告。现任和法定代表人影响总览和自查，用单独的库。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-qso-report;MODE=MySQL;DB_CLOSE_DELAY=-1")
class QsoReportTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static final String ADMIN_PWD = "Admin@123456";
    private static final String REPORTS = "/api/qso/reports";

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

    private JsonNode item4(String qa) throws Exception {
        LocalDate today = time.today();
        long id = ok(call(qa, "/api/qms/self-checks", Map.of("periodFrom", today.minusMonths(1).toString(), "periodTo", today.toString()))).get("check").get("id").asLong();
        JsonNode found = null;
        for (JsonNode e : read(qa, "/api/qms/self-checks/" + id + "/evidence")) {
            if (e.get("itemNo").asInt() == 4) {
                found = e;
            }
        }
        ok(call(qa, "/api/qms/self-checks/" + id + "/cancel", Map.of("note", "测试用，作废")));
        return found;
    }

    private Map<String, Object> report(LocalDate from, LocalDate to, LocalDate on, String password) {
        return new HashMap<>(Map.of("periodFrom", from.toString(), "periodTo", to.toString(), "reportOn", on.toString(),
                "operation", "体系运行正常，放行审核到位", "problems", "主仓一次超温，已按偏差处理", "suggestions", "建议增加备用空调", "password", password));
    }

    private void legalRep(String admin, String name, String username, LocalDate on) throws Exception {
        ok(call(admin, "/api/org/legal-reps", Map.of("title", "LEGAL_REP", "personName", name, "username", username, "appointedOn", on.toString(), "password", ADMIN_PWD)));
    }

    @Test
    void qsoReportsInWritingAndTheLegalRepresentativeReceives() throws Exception {
        String admin = login("admin", ADMIN_PWD);
        String qso = login("qso1", PWD);
        String qa = login("qa1", PWD);
        String viewer = login("viewer1", PWD);
        LocalDate today = time.today();
        LocalDate from = today.minusMonths(6);

        // 没有现任：不能提交，也不提醒报告到期
        rejected(call(qso, REPORTS, report(from, today, today, PWD)), "还没有生效的质量安全负责人任职");
        assertThat(read(qa, REPORTS).get("check").get("due").isNull()).isTrue();
        assertThat(todos(qso)).doesNotContain("QSO_REPORT_DUE");

        long appointment = ok(call(admin, "/api/qso/appointments", Map.of("username", "qso1", "personName", "张质量", "majorField", "CHEMISTRY", "yearsExperience", 8,
                "appointedOn", today.minusYears(1).toString()))).get("id").asLong();
        upload(admin, "QSO_APPOINTMENT", appointment);
        ok(call(admin, "/api/qso/appointments/" + appointment + "/activate", Map.of("password", ADMIN_PWD)));
        // 刚在系统里生效：首份报告从生效日起算，还没到期
        JsonNode check = read(qa, REPORTS).get("check");
        assertThat(check.get("due").asText()).isEqualTo(today.plusMonths(6).toString());
        assertThat(check.get("state").asText()).isEqualTo("OK");
        JsonNode ev = item4(qa);
        assertThat(ev.get("details").toString()).contains("还没有向法定代表人书面报告过");

        // 生效超过周期还没报告：总览提醒现任，自查提示
        jdbc.update("update qso_appointment set activated_at = ? where id = ?", today.minusMonths(7).atStartOfDay(), appointment);
        assertThat(todos(qso)).contains("QSO_REPORT_DUE").contains("书面报告已逾期");
        assertThat(todos(admin)).contains("QSO_REPORT_DUE");
        ev = item4(qa);
        assertThat(ev.get("level").asText()).isEqualTo("WARN");
        assertThat(ev.get("summary").asText()).contains("已逾期");

        // 参考数字：期间不对拒绝
        assertThat(read(qso, REPORTS + "/facts?from=" + from + "&to=" + today).toString()).contains("成品上市放行").contains("投诉").contains("CAPA");
        mvc.perform(get(REPORTS + "/facts?from=" + today + "&to=" + from).header("Authorization", "Bearer " + qso)).andExpect(status().isBadRequest());

        // 提交：只有 QSO 且是现任；密码、日期、必填
        call(qa, REPORTS, report(from, today, today, PWD)).andExpect(status().isForbidden());
        call(admin, REPORTS, report(from, today, today, ADMIN_PWD)).andExpect(status().isForbidden());
        ok(call(admin, "/api/users", Map.of("username", "qso2", "displayName", "质量副经理", "password", "Lamp#Rv2026x", "roles", java.util.List.of("QSO"))));
        rejected(call(login("qso2", "Lamp#Rv2026x"), REPORTS, report(from, today, today, "Lamp#Rv2026x")), "只有现任质量安全负责人");
        call(qso, REPORTS, report(from, today, today, "wrong")).andExpect(status().isBadRequest());
        rejected(call(qso, REPORTS, report(today, from, today, PWD)), "不能晚于结束日期");
        rejected(call(qso, REPORTS, report(from, today.plusDays(1), today, PWD)), "不能晚于今天");
        rejected(call(qso, REPORTS, report(from, today, today.minusDays(1), PWD)), "不能早于报告期结束日期");
        rejected(call(qso, REPORTS, report(from.minusYears(2), from.minusYears(2), today.minusYears(2), PWD)), "不能早于您的任职日期");
        Map<String, Object> noProblems = report(from, today, today, PWD);
        noProblems.put("problems", " ");
        rejected(call(qso, REPORTS, noProblems), "没有的写“无”");
        JsonNode r1 = ok(call(qso, REPORTS, report(from, today, today, PWD)));
        long id1 = r1.get("id").asLong();
        assertThat(r1.get("state").asText()).isEqualTo("PENDING");
        assertThat(r1.get("qsoName").asText()).isEqualTo("张质量");
        assertThat(r1.get("systemFacts").size()).isEqualTo(7);
        rejected(call(qso, REPORTS, report(from, today, today, PWD)), "已有一份有效报告");

        // 不再逾期，但没签收：提醒管理员和 QSO，自查仍要注意
        assertThat(todos(qso)).doesNotContain("QSO_REPORT_DUE").contains("QSO_REPORT_RECEIPT");
        assertThat(todos(admin)).contains("QSO_REPORT_RECEIPT").contains(r1.get("reportNo").asText());
        assertThat(item4(qa).get("summary").asText()).contains("还没有法定代表人签收");

        // 纸质签收：QA 不能登记；要扫描件；日期在报告日到今天之间；那天要有在任的人
        String receipt = REPORTS + "/" + id1 + "/receipt";
        Map<String, Object> paper = Map.of("receivedOn", today.toString(), "byProxy", false, "opinion", "同意，请落实备用空调");
        call(qa, receipt, paper).andExpect(status().isForbidden());
        rejected(call(admin, receipt, paper), "扫描件");
        rejected(call(admin, receipt, Map.of("receivedOn", today.minusDays(1).toString(), "byProxy", false)), "不能早于报告日期");
        rejected(call(admin, receipt, Map.of("receivedOn", today.plusDays(1).toString(), "byProxy", false)), "不能晚于今天");
        rejected(call(admin, receipt, Map.of("receivedOn", today.toString(), "byProxy", true)), "没有在任的被委托人");
        upload(qso, "QSO_REPORT", id1);
        JsonNode received = ok(call(admin, receipt, paper));
        assertThat(received.get("state").asText()).isEqualTo("RECEIVED");
        assertThat(received.get("receiverName").asText()).isEqualTo("王总（示例）");
        assertThat(received.get("receiptOnline").asBoolean()).isFalse();
        rejected(call(admin, receipt, paper), "签收");
        assertThat(todos(admin)).doesNotContain("QSO_REPORT_RECEIPT");
        assertThat(read(qa, REPORTS).get("check").get("due").asText()).isEqualTo(today.plusMonths(6).toString());

        // 只给管理层和质量部看：其他岗位看不到列表、详情、统计、附件和导出
        long file = read(qa, "/api/attachments?ownerType=QSO_REPORT&ownerId=" + id1).get(0).get("id").asLong();
        String[] restricted = {REPORTS, REPORTS + "/" + id1, REPORTS + "/facts?from=" + from + "&to=" + today,
                "/api/attachments?ownerType=QSO_REPORT&ownerId=" + id1, "/api/attachments/" + file + "/download"};
        for (String user : new String[]{"viewer1", "sales1", "purchase1", "prod1", "finance1"}) {
            String t = login(user, PWD);
            for (String url : restricted) {
                mvc.perform(get(url).header("Authorization", "Bearer " + t)).andExpect(status().isForbidden());
            }
            mvc.perform(get("/api/reports/qso-reports").header("Authorization", "Bearer " + t)).andExpect(status().is4xxClientError());
            assertThat(read(t, "/api/qso").get("reportsVisible").asBoolean()).isFalse();
        }
        for (String t : new String[]{admin, qa, qso}) {
            for (String url : restricted) {
                mvc.perform(get(url).header("Authorization", "Bearer " + t)).andExpect(status().isOk());
            }
            assertThat(read(t, "/api/qso").get("reportsVisible").asBoolean()).isTrue();
        }

        // 作废：QA 不能；作废后同一报告期可以重新提交
        call(qa, REPORTS + "/" + id1 + "/void", Map.of("reason", "x")).andExpect(status().isForbidden());
        call(qso, REPORTS + "/" + id1 + "/void", Map.of("reason", " ")).andExpect(status().isBadRequest());
        ok(call(qso, REPORTS + "/" + id1 + "/void", Map.of("reason", "报告期写错")));
        rejected(call(qso, REPORTS + "/" + id1 + "/void", Map.of("reason", "再作废")), "已作废");
        assertThat(todos(qso)).contains("QSO_REPORT_DUE");
        long id2 = ok(call(qso, REPORTS, report(from, today, today, PWD))).get("id").asLong();

        // 系统内签收：不是法定代表人不行；法定代表人关联了账号的，用自己的密码签收
        rejected(call(viewer, REPORTS + "/" + id2 + "/sign", Map.of("password", PWD)), "只有在任的法定代表人");
        legalRep(admin, "李总", "viewer1", today);
        assertThat(read(viewer, REPORTS).get("signAs").asText()).isEqualTo("法定代表人");
        assertThat(read(qa, REPORTS).get("signAs").isNull()).isTrue();
        // 法定代表人本人按账号放行，不看岗位；附件也能看
        assertThat(read(viewer, "/api/qso").get("reportsVisible").asBoolean()).isTrue();
        read(viewer, REPORTS + "/" + id2);
        read(viewer, "/api/attachments?ownerType=QSO_REPORT&ownerId=" + id1);
        call(viewer, REPORTS + "/" + id2 + "/sign", Map.of("password", "wrong")).andExpect(status().isBadRequest());
        JsonNode signed = ok(call(viewer, REPORTS + "/" + id2 + "/sign", Map.of("password", PWD, "opinion", "同意")));
        assertThat(signed.get("receiverName").asText()).isEqualTo("李总");
        assertThat(signed.get("receiptOnline").asBoolean()).isTrue();
        assertThat(item4(qa).get("summary").asText()).doesNotContain("逾期").doesNotContain("还没有法定代表人签收");

        // 被委托人签收；报告人自己是被委托人时不能签自己的报告
        long id3 = ok(call(qso, REPORTS, report(from.plusDays(1), today, today, PWD))).get("id").asLong();
        long proxy = ok(call(admin, "/api/org/proxies", Map.of("personName", "张质量", "username", "qso1", "jobTitle", "质量总监", "duties", "代为全面管理", "powers", "批准",
                "signedOn", today.toString(), "validFrom", today.toString()))).get("id").asLong();
        rejected(call(qso, REPORTS + "/" + id3 + "/sign", Map.of("password", PWD)), "签收人不能是报告人");
        ok(call(admin, "/api/org/proxies/" + proxy + "/revoke", Map.of("note", "换人")));
        ok(call(admin, "/api/org/proxies", Map.of("personName", "赵副总", "username", "qa1", "jobTitle", "常务副总", "duties", "代为全面管理", "powers", "批准",
                "signedOn", today.toString(), "validFrom", today.toString())));
        JsonNode byProxy = ok(call(qa, REPORTS + "/" + id3 + "/sign", Map.of("password", PWD)));
        assertThat(byProxy.get("receiverTitle").asText()).isEqualTo("被委托人");
        assertThat(byProxy.get("receiverName").asText()).isEqualTo("赵副总");

        // 导出、审计
        mvc.perform(get("/api/reports/qso-reports").header("Authorization", "Bearer " + qa)).andExpect(status().isOk());
        assertThat(jdbc.queryForList("select action from audit_log", String.class)).contains("提交质量管理体系运行报告", "登记质量管理体系运行报告签收",
                "签收质量管理体系运行报告", "作废质量管理体系运行报告");
    }
}
