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

/** 投诉的指定、调查、评价和关闭，不良反应监测记录，有因启动自查。影响总览和自查，用单独的库。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-vigilance;MODE=MySQL;DB_CLOSE_DELAY=-1")
class ComplaintVigilanceTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static final String ADMIN_PWD = "Admin@123456";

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
        LocalDate today = time.today();
        long id = ok(call(qa, "/api/qms/self-checks", Map.of("periodFrom", today.minusDays(5).toString(), "periodTo", today.toString()))).get("check").get("id").asLong();
        JsonNode found = null;
        for (JsonNode e : read(qa, "/api/qms/self-checks/" + id + "/evidence")) {
            if (e.get("itemNo").asInt() == item) {
                found = e;
            }
        }
        ok(call(qa, "/api/qms/self-checks/" + id + "/cancel", Map.of("note", "测试用，作废")));
        return found;
    }

    private long fg(String t) throws Exception {
        for (JsonNode i : read(t, "/api/items")) {
            if ("FG".equals(i.get("itemType").asText())) {
                return i.get("id").asLong();
            }
        }
        throw new AssertionError();
    }

    private Map<String, Object> complaint(long item, LocalDate received, String category, String severity) {
        return new HashMap<>(Map.of("receivedDate", received.toString(), "channel", "客服热线", "itemId", item, "category", category, "severity", severity,
                "description", "测试投诉"));
    }

    private Map<String, Object> close() {
        return Map.of("conclusion", "已处理", "password", PWD);
    }

    private JsonNode findComplaint(String t, long id) throws Exception {
        for (JsonNode c : read(t, "/api/complaints")) {
            if (c.get("id").asLong() == id) {
                return c;
            }
        }
        throw new AssertionError(id);
    }

    @Test
    void qualityComplaintGoesThroughAssignInvestigateEvaluateClose() throws Exception {
        String admin = login("admin", ADMIN_PWD);
        String qa = login("qa1", PWD);
        String qso = login("qso1", PWD);
        String sales = login("sales1", PWD);
        LocalDate today = time.today();
        JsonNode c = ok(call(sales, "/api/complaints", complaint(fg(qa), today, "QUALITY", "NORMAL")));
        String url = "/api/complaints/" + c.get("id").asLong();
        assertThat(c.get("stage").asText()).isEqualTo("ASSIGN");

        rejected(call(qso, url + "/close", close()), "还没有提交调查");
        rejected(call(qa, url + "/investigate", Map.of("investigation", "x")), "请先指定处理人");
        rejected(call(qso, url + "/assign", Map.of("username", "sales1")), "不是在任的投诉处理人员");

        // 指定销售为处理人；同一人同一职责只能有一条在任
        Map<String, Object> person = Map.of("duty", "COMPLAINT", "username", "sales1", "qualification", "参加过投诉处理培训", "startedOn", today.toString());
        call(sales, "/api/complaints/staff", person).andExpect(status().isForbidden());
        long staffId = ok(call(admin, "/api/complaints/staff", person)).get("id").asLong();
        rejected(call(admin, "/api/complaints/staff", person), "已经是投诉处理人员");
        rejected(call(admin, "/api/complaints/staff", Map.of("duty", "COMPLAINT", "username", "oem1", "qualification", "x", "startedOn", today.toString())), "不是本企业在用的内部账号");

        assertThat(ok(call(qso, url + "/assign", Map.of("username", "sales1"))).get("stage").asText()).isEqualTo("INVESTIGATE");
        rejected(call(qa, url + "/investigate", Map.of("investigation", "x")), "只有处理人");
        rejected(call(qa, url + "/evaluate", Map.of("relation", "UNRELATED", "evaluation", "x")), "还没有提交调查");
        assertThat(ok(call(sales, url + "/investigate", Map.of("investigation", "查了留样，泵头卡滞"))).get("stage").asText()).isEqualTo("EVALUATE");
        rejected(call(qso, url + "/close", close()), "质量部门还没有评价");
        rejected(call(qa, url + "/evaluate", Map.of("relation", "RELATED", "evaluation", "泵头装配问题")), "请写明采取的措施");
        call(sales, url + "/evaluate", Map.of("relation", "RELATED", "evaluation", "x")).andExpect(status().isForbidden());
        ok(call(qa, url + "/evaluate", Map.of("relation", "RELATED", "evaluation", "泵头装配问题", "measures", "加严泵头来料检验")));

        // 调整类别后评价要重做，调查保留
        JsonNode again = ok(call(qa, url + "/classify", Map.of("category", "PACKAGE", "severity", "NORMAL", "reason", "属于包装问题")));
        assertThat(again.get("stage").asText()).isEqualTo("EVALUATE");
        ok(call(qa, url + "/evaluate", Map.of("relation", "RELATED", "evaluation", "泵头装配问题", "measures", "加严泵头来料检验")));
        JsonNode done = ok(call(qso, url + "/close", close()));
        assertThat(done.get("status").asText()).isEqualTo("CLOSED");
        assertThat(done.get("capa").asText()).isEqualTo("加严泵头来料检验");
        rejected(call(sales, url + "/investigate", Map.of("investigation", "再改")), "已关闭");

        // 物流投诉只要求调查，不用质量部门评价；处理人卸任后回到待指定
        JsonNode l = ok(call(sales, "/api/complaints", complaint(fg(qa), today, "LOGISTICS", "NORMAL")));
        String lurl = "/api/complaints/" + l.get("id").asLong();
        ok(call(qso, lurl + "/assign", Map.of("username", "sales1")));
        ok(call(qso, "/api/complaints/staff/" + staffId + "/end", Map.of("endedOn", today.toString(), "reason", "调岗")));
        assertThat(findComplaint(qa, l.get("id").asLong()).get("stage").asText()).isEqualTo("ASSIGN");
        rejected(call(sales, lurl + "/investigate", Map.of("investigation", "x")), "请先指定处理人");
        ok(call(qso, lurl + "/assign", Map.of("username", "qa1")));
        assertThat(ok(call(qa, lurl + "/investigate", Map.of("investigation", "快递挤压"))).get("stage").asText()).isEqualTo("CLOSE");
        ok(call(qa, lurl + "/close", close()));
    }

    @Test
    void seriousAdverseNeedsRecordAndSubmittedCauseCheck() throws Exception {
        String qa = login("qa1", PWD);
        String qso = login("qso1", PWD);
        String viewer = login("viewer1", PWD);
        LocalDate today = time.today();
        long item = fg(qa);
        Map<String, Object> req = complaint(item, today.minusDays(5), "ADVERSE", "NORMAL");
        req.put("adverse", Map.of("affectedPerson", "李某，女，40 岁", "medical", "门诊开药"));
        JsonNode c = ok(call(qa, "/api/complaints", req));
        long id = c.get("id").asLong();
        String url = "/api/complaints/" + id;
        assertThat(c.get("reportDeadline").asText()).isEqualTo(today.plusDays(25).toString());
        assertThat(c.get("needsCauseCheck").asBoolean()).isFalse();

        // 个人健康信息只给登记和处理的岗位；导出同样限制
        JsonNode masked = findComplaint(viewer, id);
        assertThat(masked.get("affectedPerson").isNull()).isTrue();
        assertThat(masked.get("medical").isNull()).isTrue();
        assertThat(findComplaint(qa, id).get("affectedPerson").asText()).contains("李某");
        mvc.perform(get("/api/reports/adverse-records").header("Authorization", "Bearer " + viewer)).andExpect(status().isForbidden());
        for (String key : List.of("adverse-records", "vigilance-staff", "cause-checks", "complaints")) {
            mvc.perform(get("/api/reports/" + key).header("Authorization", "Bearer " + qa)).andExpect(status().isOk());
        }

        // 先按一般上报，再升级为可能引发较大社会影响：不会倒算成迟报，但要自查
        ok(call(qa, url + "/report", Map.of("reportNo", "ADR-1", "reportedDate", today.toString())));
        JsonNode up = ok(call(qa, url + "/classify", Map.of("category", "ADVERSE", "severity", "SOCIAL", "reason", "多人反映")));
        assertThat(up.get("reportDeadline").asText()).isEqualTo(today.plusDays(25).toString());
        assertThat(up.get("analysisDeadline").asText()).isEqualTo(today.plusDays(5).toString());
        rejected(call(qa, url + "/classify", Map.of("category", "QUALITY", "severity", "NORMAL", "reason", "x")), "已登记监测上报");
        assertThat(todos(qa)).contains("不良反应还没有启动自查");
        assertThat(evidence(qa, 23).toString()).contains("还没有启动自查", "监测记录缺报告者信息、症状或者体征、不良反应发生日期");

        ok(call(qso, url + "/assign", Map.of("username", "qa1")));
        ok(call(qa, url + "/investigate", Map.of("investigation", "核对配方和批记录")));
        ok(call(qso, url + "/evaluate", Map.of("relation", "POSSIBLE", "evaluation", "香精可能致敏", "measures", "暂停发货")));
        rejected(call(qso, url + "/close", close()), "监测记录缺报告者信息");
        rejected(call(qa, url + "/adverse-record", Map.of("occurredOn", today.toString())), "不能晚于受理日期");
        ok(call(qa, url + "/adverse-record", Map.of("consumer", "李某 139****0000", "symptoms", "红肿", "occurredOn", today.minusDays(6).toString())));
        rejected(call(qso, url + "/close", close()), "要先完成有因启动自查");

        rejected(call(qa, "/api/qms/cause-checks", Map.of("cause", "ADVERSE", "happenedOn", today.toString(), "reason", "x", "controls", "y")), "请在“投诉”里");
        JsonNode k = ok(call(qa, "/api/qms/cause-checks/from-complaint/" + id, Map.of("reason", "多人不良反应", "controls", "暂停发货")));
        rejected(call(qa, "/api/qms/cause-checks/from-complaint/" + id, Map.of("reason", "x", "controls", "y")), "已有自查");
        String kurl = "/api/qms/cause-checks/" + k.get("id").asLong();
        assertThat(k.get("authorityDue").asText()).isEqualTo(today.plusDays(5).toString());

        // 同一产品的另一件并进来，期限取最早的
        JsonNode c2 = ok(call(qa, "/api/complaints", complaint(item, today.minusDays(9), "ADVERSE", "SOCIAL")));
        JsonNode linked = ok(call(qa, kurl + "/complaints", Map.of("complaintIds", List.of(c2.get("id").asLong()))));
        assertThat(linked.get("authorityDue").asText()).isEqualTo(today.plusDays(1).toString());

        rejected(call(qa, kurl + "/submit", Map.of()), "还缺自查方案、自查的方面、发现的问题、产品质量安全评价、整改措施");
        ok(call(qa, kurl + "/content", Map.of("controls", "暂停发货", "plan", "查原料和工艺", "aspects", List.of("MATERIAL", "PROCESS"), "problems", "香精批次更换",
                "assessment", "风险可控", "measures", "更换香精")));
        ok(call(qa, kurl + "/capas", Map.of("actionType", "CORRECTIVE", "description", "更换香精供应商", "owner", "采购", "dueDate", today.plusDays(10).toString())));
        ok(call(qa, kurl + "/submit", Map.of()));
        call(qa, kurl + "/approve", Map.of("password", PWD)).andExpect(status().isForbidden());
        ok(call(qso, kurl + "/reject", Map.of("note", "补充检验")));
        ok(call(qso, kurl + "/submit", Map.of()));
        rejected(call(qso, kurl + "/approve", Map.of("password", PWD)), "批准人不能是提交人");
        ok(call(qso, kurl + "/reject", Map.of("note", "换人提交")));
        ok(call(qa, kurl + "/submit", Map.of()));
        assertThat(todos(qso)).contains("有因启动自查报告待批准", "自查报告待报送");
        ok(call(qso, kurl + "/approve", Map.of("password", PWD)));

        rejected(call(qso, url + "/close", close()), "还没有登记报送");
        Map<String, Object> release = Map.of("systemAssessment", "风险因素已消除", "password", PWD);
        rejected(call(qso, kurl + "/close", release), "还没有登记向法定代表人报告");
        ok(call(qa, kurl + "/rep-report", Map.of("reportedOn", today.toString(), "feedback", "质量部、供应链部")));
        rejected(call(qso, kurl + "/close", release), "还没有登记报送");
        ok(call(qa, kurl + "/authority-report", Map.of("reportedOn", today.toString(), "authority", "省监测中心、省药监局")));
        assertThat(ok(call(qso, url + "/close", close())).get("status").asText()).isEqualTo("CLOSED");
        rejected(call(qso, kurl + "/close", release), "还没有验证，不能解除控制");
        rejected(call(qa, kurl + "/cancel", Map.of("note", "x")), "不能作废");

        long capa = read(qa, kurl).get("capas").get(0).get("id").asLong();
        ok(call(qa, "/api/qms/capas/" + capa + "/done", Map.of("note", "已更换")));
        ok(call(qso, "/api/qms/capas/" + capa + "/verify", Map.of("effective", true, "note", "有效", "password", PWD)));
        JsonNode closed = ok(call(qso, kurl + "/close", release));
        assertThat(closed.get("status").asText()).isEqualTo("CLOSED");
        assertThat(evidence(qa, 23).toString()).doesNotContain(c.get("complaintNo").asText() + "：监测记录");
        assertThat(evidence(qa, 11).toString()).contains(k.get("checkNo").asText());
    }

    @Test
    void samplingFailureStartsCheckWithoutComplaintAndCanBeCancelled() throws Exception {
        String qa = login("qa1", PWD);
        LocalDate today = time.today();
        JsonNode k = ok(call(qa, "/api/qms/cause-checks", Map.of("cause", "SAMPLING", "happenedOn", today.toString(), "causeRef", "CJ-001", "reason", "菌落总数超标",
                "itemId", fg(qa), "controls", "停止销售，封存库存")));
        assertThat(k.get("authorityDue").isNull()).isTrue();
        assertThat(todos(qa)).contains(k.get("checkNo").asText());
        JsonNode c = ok(call(qa, "/api/qms/cause-checks/" + k.get("id").asLong() + "/cancel", Map.of("note", "报告有误，复检合格")));
        assertThat(c.get("status").asText()).isEqualTo("CANCELLED");
        assertThat(todos(qa)).doesNotContain(k.get("checkNo").asText());
    }

    @Test
    void selfCheckReportsMissingDesignatedStaff() throws Exception {
        String qa = login("qa1", PWD);
        String qso = login("qso1", PWD);
        String today = time.today().toString();
        for (JsonNode s : read(qa, "/api/complaints/staff").get("staff")) {
            if (s.get("endedOn").isNull() && "ADVERSE".equals(s.get("duty").asText())) {
                assertThat(evidence(qa, 23).toString()).contains("不良反应监测人员 " + s.get("personName").asText());
                ok(call(qso, "/api/complaints/staff/" + s.get("id").asLong() + "/end", Map.of("endedOn", today, "reason", "调岗")));
            }
        }
        assertThat(todos(qa)).contains("还没有指定不良反应监测人员");
        // 今天卸任的今天还算在任，历史期间不受影响；重新指定后不再提醒
        ok(call(qso, "/api/complaints/staff", Map.of("duty", "ADVERSE", "username", "qa1", "qualification", "复训合格", "startedOn", today)));
        assertThat(todos(qa)).doesNotContain("还没有指定不良反应监测人员");
    }
}
