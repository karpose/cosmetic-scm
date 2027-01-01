package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 从业人员健康检查、培训计划和档案、质量安全负责人考核和学时。影响总览和自查，用单独的库。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-staff;MODE=MySQL;DB_CLOSE_DELAY=-1")
class StaffTrainingTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static final String ADMIN_PWD = "Admin@123456";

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

    private String todos(String t) throws Exception {
        return read(t, "/api/dashboard").get("todos").toString();
    }

    private JsonNode evidence(String qa, int item) throws Exception {
        return evidence(qa, item, time.today().minusDays(5));
    }

    private JsonNode evidence(String qa, int item, LocalDate from) throws Exception {
        LocalDate today = time.today();
        long id = ok(call(qa, "/api/qms/self-checks", Map.of("periodFrom", from.toString(), "periodTo", today.toString()))).get("check").get("id").asLong();
        JsonNode found = null;
        for (JsonNode e : read(qa, "/api/qms/self-checks/" + id + "/evidence")) {
            if (e.get("itemNo").asInt() == item) {
                found = e;
            }
        }
        ok(call(qa, "/api/qms/self-checks/" + id + "/cancel", Map.of("note", "测试用，作废")));
        return found;
    }

    private long staffId(String qa, String no) throws Exception {
        for (JsonNode s : read(qa, "/api/staff").get("staff")) {
            if (no.equals(s.get("staffNo").asText())) {
                return s.get("id").asLong();
            }
        }
        throw new AssertionError(no);
    }

    private static Map<String, Object> staff(String no, String name, String post, boolean direct, LocalDate since) {
        return new HashMap<>(Map.of("staffNo", no, "name", name, "postName", post, "directProduction", direct, "hiredOn", since.toString(), "postSince", since.toString()));
    }

    private static Map<String, Object> check(LocalDate on, boolean fit) {
        return new HashMap<>(Map.of("checkedOn", on.toString(), "institution", "市疾控中心", "fit", fit));
    }

    private static Map<String, Object> attendee(long id, Boolean passed) {
        Map<String, Object> m = new HashMap<>();
        m.put("staffId", id);
        m.put("passed", passed);
        return m;
    }

    private static Map<String, Object> session(String kind, LocalDate on, String hours, String post, List<Map<String, Object>> people) {
        Map<String, Object> m = new HashMap<>(Map.of("kind", kind, "category", "SKILL", "topic", "岗位培训", "content", "岗位职责", "method", "PRACTICE", "trainedOn", on.toString(),
                "hours", new BigDecimal(hours), "trainer", "部门负责人", "attendees", people));
        m.put("assessMethod", "实操");
        m.put("targetPost", post);
        return m;
    }

    @Test
    void healthChecksAndPostTraining() throws Exception {
        String qa = login("qa1", PWD);
        String qso = login("qso1", PWD);
        LocalDate today = time.today();

        // 示例：打样员快到期，其他人都有上岗考核
        JsonNode o = read(qa, "/api/staff");
        assertThat(o.get("healthProblems").asInt()).isZero();
        assertThat(o.get("healthDueSoon").asInt()).isEqualTo(1);
        assertThat(o.get("postMissing").asInt()).isZero();
        // 示例只预置当年培训计划。初始自查只看今天，避免年初把上一年纳入检查。
        assertThat(evidence(qa, 11, today).get("summary").asText()).contains("没有发现问题");
        assertThat(todos(qa)).contains("STAFF_HEALTH").contains("30 天内到期").doesNotContain("打样员");

        // 登记：查重、日期、账号
        Map<String, Object> req = staff("T-01", "张三三", "灌装打样", true, today.minusDays(3));
        long id = ok(call(qa, "/api/staff", req)).get("id").asLong();
        rejected(call(qa, "/api/staff", req), "工号 T-01 已存在");
        Map<String, Object> dupUser = staff("T-02", "李四", "质量检验", false, today);
        dupUser.put("username", "qa1");
        rejected(call(qa, "/api/staff", dupUser), "已关联另一位");
        dupUser.put("username", "oem1");
        rejected(call(qa, "/api/staff", dupUser), "内部账号");
        Map<String, Object> wrong = staff("T-02", "李四", "质量检验", false, today);
        wrong.put("postSince", today.minusDays(1).toString());
        rejected(call(qa, "/api/staff", wrong), "不能早于入职日期");

        // 没检查、没考核：总览和自查提示人数，不带姓名
        assertThat(todos(qso)).contains("1 人没有有效的健康检查").contains("STAFF_POST_TRAINING").doesNotContain("张三三");
        JsonNode ev = evidence(qa, 11);
        assertThat(ev.get("level").asText()).isEqualTo("WARN");
        assertThat(ev.get("details").toString()).contains("1 人没有有效的健康检查").contains("1 人没有现岗位").doesNotContain("张三三");

        // 健康检查
        String url = "/api/staff/" + id + "/health-checks";
        rejected(call(qa, url, check(today.plusDays(1), true)), "不能晚于今天");
        rejected(call(qa, url, check(today, false)), "岗位安排");
        Map<String, Object> tooLong = check(today, true);
        tooLong.put("validUntil", today.plusYears(1).plusDays(1).toString());
        rejected(call(qa, url, tooLong), "最长 1 年");
        JsonNode c = ok(call(qa, url, check(today, true)));
        assertThat(c.get("validUntil").asText()).isEqualTo(today.plusYears(1).toString());
        rejected(call(qa, url, check(today, true)), "已登记过");
        // 上岗 3 天后才检查，自查列出
        assertThat(evidence(qa, 11).get("details").toString()).contains("1 人上岗后才首次健康检查").doesNotContain("没有有效的健康检查");
        // 路径里的人员不对，当不存在
        call(qa, "/api/staff/" + staffId(qa, "YG-004") + "/health-checks/" + c.get("id").asLong() + "/void", Map.of("reason", "x")).andExpect(status().isNotFound());
        ok(call(qa, url + "/" + c.get("id").asLong() + "/void", Map.of("reason", "日期录错")));
        rejected(call(qa, url + "/" + c.get("id").asLong() + "/void", Map.of("reason", "再作废")), "已作废");
        Map<String, Object> unfit = check(today, false);
        unfit.put("handling", "调离打样岗位");
        long unfitId = ok(call(qa, url, unfit)).get("id").asLong();
        assertThat(read(qa, "/api/staff/" + id).get("staff").get("health").asText()).isEqualTo("UNFIT");
        assertThat(todos(qa)).contains("1 人没有有效的健康检查").doesNotContain("不宜");
        assertThat(jdbc.queryForList("select detail from audit_log where action = '登记健康检查'", String.class)).noneMatch(d -> d.contains("不宜"));

        // 上岗考核：要有岗位和结果，岗位对得上才算；不合格不算；作废后又没有了
        String sessions = "/api/staff/training/sessions";
        rejected(call(qa, sessions, session("ONBOARD", today, "2", null, List.of(attendee(id, true)))), "要填培训岗位");
        rejected(call(qa, sessions, session("ONBOARD", today, "2", "灌装打样", List.of(attendee(id, null)))), "考核结果");
        rejected(call(qa, sessions, session("ONBOARD", today, "2", "灌装打样", List.of(attendee(id, true), attendee(id, true)))), "重复");
        rejected(call(qa, sessions, session("ONBOARD", today.plusDays(1), "2", "灌装打样", List.of(attendee(id, true)))), "不能晚于今天");
        ok(call(qa, sessions, session("ONBOARD", today, "2", "灌装打样", List.of(attendee(id, false)))));
        ok(call(qa, sessions, session("ONBOARD", today, "2", "别的岗位", List.of(attendee(id, true)))));
        assertThat(read(qa, "/api/staff/" + id).get("staff").get("postPassedOn").isNull()).isTrue();
        long passed = ok(call(qa, sessions, session("ONBOARD", today, "2", "灌装打样", List.of(attendee(id, true))))).get("id").asLong();
        JsonNode d = read(qa, "/api/staff/" + id);
        assertThat(d.get("staff").get("postPassedOn").asText()).isEqualTo(today.toString());
        assertThat(d.get("staff").get("postPassedLate").asBoolean()).isTrue();
        assertThat(d.get("trainings").size()).isEqualTo(3);
        ok(call(qa, sessions + "/" + passed + "/void", Map.of("reason", "录错人")));
        assertThat(read(qa, "/api/staff/" + id).get("staff").get("postPassedOn").isNull()).isTrue();

        // 调岗：不再要求健康检查，新岗位要重新考核；修改前后写审计
        Map<String, Object> moved = staff("T-01", "张三三", "资料整理", false, today.minusDays(3));
        moved.put("postSince", today.toString());
        ok(mvc.perform(put("/api/staff/" + id).header("Authorization", "Bearer " + qa).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(moved))));
        assertThat(read(qa, "/api/staff").get("healthProblems").asInt()).isZero();
        assertThat(jdbc.queryForObject("select max(detail) from audit_log where action = '修改从业人员'", String.class)).contains("灌装打样").contains("资料整理");

        // 离职后不再提醒、不能改，档案还在；可以重新入职
        ok(call(qa, "/api/staff/" + id + "/leave", Map.of("leftOn", today.toString())));
        rejected(call(qa, "/api/staff/" + id + "/leave", Map.of("leftOn", today.toString())), "离职");
        assertThat(read(qa, "/api/staff").get("postMissing").asInt()).isZero();
        assertThat(read(qa, "/api/staff/" + id).get("healthChecks").size()).isEqualTo(2);
        ok(call(qa, "/api/staff/" + id + "/rejoin", Map.of("postSince", today.toString())));
        ok(call(qa, "/api/staff/" + id + "/leave", Map.of("leftOn", today.toString())));

        // 只有管理员和质量部门能看：接口、附件、导出
        mvc.perform(multipart("/api/attachments").file(new MockMultipartFile("file", "健康证明.pdf", "application/pdf", "%PDF-1.4 x".getBytes(StandardCharsets.UTF_8)))
                .param("ownerType", "HEALTH_CHECK").param("ownerId", String.valueOf(unfitId)).header("Authorization", "Bearer " + qa)).andExpect(status().isOk());
        long file = read(qa, "/api/attachments?ownerType=HEALTH_CHECK&ownerId=" + unfitId).get(0).get("id").asLong();
        String[] reports = {"staff-files", "staff-health-checks", "staff-training-plans", "staff-training-records"};
        for (String user : new String[]{"viewer1", "sales1", "purchase1", "prod1", "finance1"}) {
            String t = login(user, PWD);
            for (String u : new String[]{"/api/staff", "/api/staff/" + id, "/api/staff/training", "/api/attachments?ownerType=HEALTH_CHECK&ownerId=" + unfitId,
                    "/api/attachments/" + file + "/download", "/api/reports/staff-health-checks"}) {
                mvc.perform(get(u).header("Authorization", "Bearer " + t)).andExpect(status().isForbidden());
            }
            call(t, "/api/staff", staff("X", "X", "X", false, today)).andExpect(status().isForbidden());
        }
        for (String r : reports) {
            mvc.perform(get("/api/reports/" + r).header("Authorization", "Bearer " + qa)).andExpect(status().isOk());
        }
    }

    @Test
    void planIsApprovedByTheQsoAndCarriedOut() throws Exception {
        String qa = login("qa1", PWD);
        String qso = login("qso1", PWD);
        LocalDate today = time.today();
        int year = today.getYear() - 1;
        String plans = "/api/staff/training/plans";
        rejected(call(qa, plans, Map.of("planYear", today.getYear())), "已存在");
        long id = ok(call(qa, plans, Map.of("planYear", year))).get("id").asLong();
        String url = plans + "/" + id;
        rejected(call(qa, url + "/submit", Map.of()), "还没有培训项目");
        Map<String, Object> item = new HashMap<>(Map.of("kind", "ANNUAL", "category", "LAW", "topic", "法规更新", "audience", "质量部", "hours", 40));
        rejected(call(qa, url + "/items", item), "计划完成日期");
        item.put("dueOn", today.toString());
        rejected(call(qa, url + "/items", item), year + " 年内");
        item.put("dueOn", year + "-06-30");
        JsonNode p = ok(call(qa, url + "/items", item));
        long itemId = p.get("items").get(0).get("id").asLong();
        assertThat(p.get("gaps").toString()).contains("入职培训").contains("专业知识").contains("操作技能").doesNotContain("法律知识");

        // 没批准不能按计划登记；提交人不能批准；退回重提
        long qsoStaff = staffId(qa, "YG-001");
        Map<String, Object> done = session("ANNUAL", LocalDate.of(year, 5, 1), "40", null, List.of(attendee(qsoStaff, true)));
        done.put("planItemId", itemId);
        rejected(call(qa, "/api/staff/training/sessions", done), "批准后才能");
        ok(call(qso, url + "/submit", Map.of()));
        assertThat(todos(qso)).contains("TRAINING_PLAN_APPROVE");
        call(qa, url + "/approve", Map.of("password", PWD)).andExpect(status().isForbidden());
        rejected(call(qso, url + "/approve", Map.of("password", PWD)), "批准人不能是提交人");
        ok(call(qso, url + "/return", Map.of("reason", "由质量部提交")));
        ok(call(qa, url + "/submit", Map.of()));
        rejected(call(qso, url + "/approve", Map.of("password", "wrong")), "密码");
        ok(call(qso, url + "/approve", Map.of("password", PWD)));
        rejected(call(qa, url + "/items", item), "调整计划");
        assertThat(read(qa, "/api/staff/training").get("plans").get(1).get("items").get(0).get("overdue").asBoolean()).isTrue();

        // 登记培训：年份和类型要对得上；做完不再过期；做过的不能从计划里去掉
        done.put("trainedOn", today.toString());
        rejected(call(qa, "/api/staff/training/sessions", done), "不能对应");
        done.put("trainedOn", year + "-05-01");
        done.put("kind", "OTHER");
        rejected(call(qa, "/api/staff/training/sessions", done), "类型不一致");
        done.put("kind", "ANNUAL");
        long s = ok(call(qa, "/api/staff/training/sessions", done)).get("id").asLong();
        assertThat(read(qa, "/api/staff/training").get("plans").get(1).get("items").get(0).get("done").asBoolean()).isTrue();
        assertThat(ok(call(qa, url + "/adjust", Map.of("reason", "加一项"))).get("versionNo").asInt()).isEqualTo(2);
        rejected(call(qa, url + "/items/" + itemId + "/remove", Map.of()), "不能从计划里去掉");
        item.put("topic", "多加的");
        long extra = ok(call(qa, url + "/items", item)).get("items").get(1).get("id").asLong();
        assertThat(ok(call(qa, url + "/items/" + extra + "/remove", Map.of())).get("items").size()).isEqualTo(1);

        // ---- 质量安全负责人：考核评估和学时 ----
        String admin = login("admin", ADMIN_PWD);
        String evals = "/api/qso/evaluations";
        Map<String, Object> ev = new HashMap<>(Map.of("evaluatedOn", today.toString(), "evaluator", "王总", "ability", "熟悉法规", "performance", "按时放行审核", "qualified", true));
        rejected(call(admin, evals, ev), "还没有生效的质量安全负责人");
        long appointment = ok(call(admin, "/api/qso/appointments", Map.of("username", "qso1", "personName", "张质量", "majorField", "CHEMISTRY", "yearsExperience", 8,
                "appointedOn", today.minusYears(3).toString()))).get("id").asLong();
        mvc.perform(multipart("/api/attachments").file(new MockMultipartFile("file", "任命.pdf", "application/pdf", "%PDF-1.4 x".getBytes(StandardCharsets.UTF_8)))
                .param("ownerType", "QSO_APPOINTMENT").param("ownerId", String.valueOf(appointment)).header("Authorization", "Bearer " + admin)).andExpect(status().isOk());
        ok(call(admin, "/api/qso/appointments/" + appointment + "/activate", Map.of("password", ADMIN_PWD)));
        boolean lastDay = today.getMonthValue() == 12 && today.getDayOfMonth() == 31;
        if (!lastDay) {
            assertThat(read(qa, evals).get("check").get("lastYearShort").asBoolean()).isFalse();
            // 作废那次 40 学时的培训，去年就不够了
            ok(call(qa, "/api/staff/training/sessions/" + s + "/void", Map.of("reason", "录错")));
            JsonNode check = read(qa, evals).get("check");
            assertThat(check.get("lastYearShort").asBoolean()).isTrue();
            assertThat(evidence(qa, 4).get("summary").asText()).contains("不足 40 学时");
        }

        // 逾期提醒管理员
        jdbc.update("update qso_appointment set activated_at = ? where id = ?", today.minusMonths(13).atStartOfDay(), appointment);
        assertThat(todos(admin)).contains("QSO_EVALUATION");
        call(qso, evals, ev).andExpect(status().isForbidden());
        ev.put("evaluator", "张质量");
        rejected(call(admin, evals, ev), "不能考核自己");
        ev.put("evaluator", "王总");
        ev.put("qualified", false);
        rejected(call(admin, evals, ev), "采取的措施");
        ev.put("measures", "三个月内补齐培训");
        long e1 = ok(call(admin, evals, ev)).get("id").asLong();
        rejected(call(admin, evals, ev), "已登记过");
        assertThat(todos(admin)).contains("QSO_EVALUATION").doesNotContain("补齐培训");
        assertThat(evidence(qa, 4).get("level").asText()).isEqualTo("WARN");
        ok(call(admin, evals + "/" + e1 + "/void", Map.of("reason", "结论写错")));
        ev.put("qualified", true);
        ok(call(admin, evals, ev));
        assertThat(todos(admin)).doesNotContain("QSO_EVALUATION");
        assertThat(read(qa, evals).get("check").get("due").asText()).isEqualTo(today.plusMonths(12).toString());
        String viewer = login("viewer1", PWD);
        mvc.perform(get(evals).header("Authorization", "Bearer " + viewer)).andExpect(status().isForbidden());
        mvc.perform(get("/api/attachments?ownerType=QSO_EVALUATION&ownerId=" + e1).header("Authorization", "Bearer " + viewer)).andExpect(status().isForbidden());
        mvc.perform(get("/api/reports/qso-evaluations").header("Authorization", "Bearer " + qa)).andExpect(status().isOk());
    }
}
