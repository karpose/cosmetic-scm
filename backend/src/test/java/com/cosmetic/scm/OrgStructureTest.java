package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 法定代表人、授权委托书、部门和职责，以及协助履职授权的法定代表人书面同意（自查第 1、3、5 项）。会换掉示例的法定代表人，用单独的库。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-org;MODE=MySQL;DB_CLOSE_DELAY=-1")
class OrgStructureTest {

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

    private ResultActions putCall(String t, String url, Object body) throws Exception {
        return mvc.perform(put(url).header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private JsonNode ok(ResultActions r) throws Exception {
        return json.readTree(r.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode read(String t, String url) throws Exception {
        return ok(mvc.perform(get(url).header("Authorization", "Bearer " + t)));
    }

    private void upload(String t, String ownerType, long id) throws Exception {
        mvc.perform(multipart("/api/attachments").file(new MockMultipartFile("file", "证明.pdf", "application/pdf", "%PDF-1.4 org".getBytes(StandardCharsets.UTF_8)))
                .param("ownerType", ownerType).param("ownerId", String.valueOf(id)).header("Authorization", "Bearer " + t)).andExpect(status().isOk());
    }

    private String todos(String t) throws Exception {
        return read(t, "/api/dashboard").get("todos").toString();
    }

    private Map<Integer, JsonNode> evidence(String qa) throws Exception {
        long checkId = ok(call(qa, "/api/qms/self-checks", Map.of("periodFrom", time.today().minusDays(30).toString(), "periodTo", time.today().toString())))
                .get("check").get("id").asLong();
        Map<Integer, JsonNode> byNo = new HashMap<>();
        read(qa, "/api/qms/self-checks/" + checkId + "/evidence").forEach(e -> byNo.put(e.get("itemNo").asInt(), e));
        ok(call(qa, "/api/qms/self-checks/" + checkId + "/cancel", Map.of("note", "测试用，作废")));
        return byNo;
    }

    private Map<String, Object> rep(String name, String appointedOn, String password) {
        Map<String, Object> m = new HashMap<>();
        m.put("title", "LEGAL_REP");
        m.put("personName", name);
        m.put("appointedOn", appointedOn);
        m.put("password", password);
        return m;
    }

    private Map<String, Object> proxy(String name, String signedOn) {
        Map<String, Object> m = new HashMap<>();
        m.put("personName", name);
        m.put("jobTitle", "常务副总经理");
        m.put("duties", "代为履行化妆品质量安全全面管理职责");
        m.put("powers", "批准质量方针和年度质量目标");
        m.put("signedOn", signedOn);
        m.put("validFrom", signedOn);
        return m;
    }

    private Map<String, Object> dept(String name, List<String> functions, String head, List<String> staff) {
        Map<String, Object> m = new HashMap<>();
        m.put("name", name);
        m.put("functions", functions);
        m.put("headUsername", head);
        m.put("staffUsernames", staff);
        m.put("duties", "负责" + name + "相关的质量安全工作");
        return m;
    }

    @Test
    void legalRepProxyDepartmentsAndConsent() throws Exception {
        String admin = login("admin", ADMIN_PWD);
        String qso = login("qso1", PWD);
        String qa = login("qa1", PWD);
        String today = time.today().toString();

        // 示例数据：在任法定代表人和三个部门，必需环节都有负责部门；法定代表人没有任职证明
        JsonNode o = read(qa, "/api/org");
        assertThat(o.get("current").get("personName").asText()).isEqualTo("王总（示例）");
        assertThat(o.get("departments").size()).isEqualTo(3);
        assertThat(o.get("problems").toString()).contains("没有上传任职证明").doesNotContain("关键环节");
        assertThat(todos(admin)).contains("没有上传任职证明");
        Map<Integer, JsonNode> ev = evidence(qa);
        assertThat(ev.get(1).get("summary").asText()).contains("都有负责部门和负责人");
        assertThat(ev.get(3).get("level").asText()).isEqualTo("WARN");
        assertThat(ev.get(3).get("details").toString()).contains("任职证明");

        // 权限：法定代表人只给管理员，部门给管理员和 QSO
        call(qso, "/api/org/legal-reps", rep("李总", today, PWD)).andExpect(status().isForbidden());
        call(qa, "/api/org/departments", dept("测试部", List.of("OEM"), "qa1", List.of())).andExpect(status().isForbidden());

        // 换人：密码错误不行，任职日期不能早于前任；接任后前任卸任
        call(admin, "/api/org/legal-reps", rep("李总", today, "wrong")).andExpect(status().isBadRequest());
        call(admin, "/api/org/legal-reps", rep("李总", time.today().minusYears(10).toString(), ADMIN_PWD)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("不能早于前任")));
        long oldRepId = o.get("current").get("id").asLong();
        JsonNode li = ok(call(admin, "/api/org/legal-reps", rep("李总", time.today().minusDays(10).toString(), ADMIN_PWD)));
        long repId = li.get("id").asLong();
        o = read(qa, "/api/org");
        assertThat(o.get("current").get("id").asLong()).isEqualTo(repId);
        JsonNode old = null;
        for (JsonNode r : o.get("reps")) {
            if (r.get("id").asLong() == oldRepId) {
                old = r;
            }
        }
        assertThat(old.get("status").asText()).isEqualTo("ENDED");
        assertThat(old.get("endReason").asText()).contains("李总");

        // 被委托人：签订日期不能早于法定代表人任职，不能晚于今天；同一时间只有一位
        call(admin, "/api/org/proxies", proxy("赵副总", time.today().minusDays(20).toString())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("不能早于其任职日期")));
        call(admin, "/api/org/proxies", proxy("赵副总", time.today().plusDays(1).toString())).andExpect(status().isBadRequest());
        long proxyId = ok(call(admin, "/api/org/proxies", proxy("赵副总", today))).get("id").asLong();
        call(admin, "/api/org/proxies", proxy("钱副总", today)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("已有生效的被委托人")));
        o = read(qa, "/api/org");
        assertThat(o.get("problems").toString()).contains("李总").contains("赵副总").contains("授权委托书扫描件");

        // 上传任职证明和授权委托书后，法定代表人方面没有问题
        upload(admin, "LEGAL_REP", repId);
        upload(admin, "LEGAL_REP_PROXY", proxyId);
        o = read(qa, "/api/org");
        assertThat(o.get("problems").size()).isZero();
        assertThat(todos(admin)).doesNotContain("没有上传任职证明").doesNotContain("授权委托书扫描件");
        ev = evidence(qa);
        assertThat(ev.get(3).get("summary").asText()).contains("已登记法定代表人", "被委托人有授权委托书");
        assertThat(ev.get(3).get("details").toString()).doesNotContain("任职证明");

        // 卸任时被委托人一并撤销
        call(admin, "/api/org/legal-reps/" + repId + "/end", Map.of("note", "离职")).andExpect(status().isOk());
        o = read(qa, "/api/org");
        assertThat(o.get("current").isNull()).isTrue();
        assertThat(o.get("proxies").get(0).get("status").asText()).isEqualTo("REVOKED");
        assertThat(o.get("problems").toString()).contains("还没有登记法定代表人");
        call(admin, "/api/org/proxies", proxy("赵副总", today)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("先登记")));

        // 先让 qso1 成为现任质量安全负责人
        long apptId = ok(call(admin, "/api/qso/appointments", Map.of("username", "qso1", "personName", "姓名qso1", "majorField", "CHEMISTRY",
                "education", "本科", "yearsExperience", 8, "experience", "化妆品企业质量管理", "appointedOn", today))).get("id").asLong();
        upload(admin, "QSO_APPOINTMENT", apptId);
        ok(call(admin, "/api/qso/appointments/" + apptId + "/activate", Map.of("password", ADMIN_PWD)));

        // 没有在任的法定代表人，不能签发协助履职授权
        Map<String, Object> dl = new HashMap<>(Map.of("delegateUsername", "qa1", "duties", List.of("RELEASE"), "scope", "协助放行记录审核",
                "validFrom", today, "validTo", time.today().plusMonths(6).toString(), "consentOn", today,
                "qualification", "药学本科", "password", PWD));
        call(qso, "/api/qso/delegations", dl).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("法定代表人")));
        long rep2 = ok(call(admin, "/api/org/legal-reps", rep("孙总", time.today().minusDays(5).toString(), ADMIN_PWD))).get("id").asLong();
        upload(admin, "LEGAL_REP", rep2);
        dl.put("consentOn", time.today().minusDays(6).toString());
        call(qso, "/api/qso/delegations", dl).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("任职日期")));
        dl.put("consentOn", time.today().plusDays(1).toString());
        call(qso, "/api/qso/delegations", dl).andExpect(status().isBadRequest());
        dl.put("consentOn", today);
        JsonNode d = ok(call(qso, "/api/qso/delegations", dl));
        assertThat(d.get("consentBy").asText()).contains("孙总");
        assertThat(d.get("consentMissing").asBoolean()).isFalse();

        // 部门：负责人要在用账号；修改记录前后的值；停用后必需环节没人负责
        call(qso, "/api/org/departments", dept("测试部", List.of("OEM"), "nobody", List.of())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("在用的内部账号")));
        call(qso, "/api/org/departments", dept("质量部（示例）", List.of("OEM"), "qa1", List.of())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("已存在")));
        JsonNode sales = null;
        for (JsonNode x : read(qa, "/api/org").get("departments")) {
            if (x.get("name").asText().startsWith("销售部")) {
                sales = x;
            }
        }
        Map<String, Object> off = dept(sales.get("name").asText(), List.of("SALES"), "sales1", List.of("viewer1"));
        off.put("active", false);
        ok(putCall(qso, "/api/org/departments/" + sales.get("id").asLong(), off));
        o = read(qa, "/api/org");
        assertThat(o.get("problems").toString()).contains("产品销售");
        assertThat(todos(admin)).contains("产品销售");
        ev = evidence(qa);
        assertThat(ev.get(1).get("level").asText()).isEqualTo("WARN");
        assertThat(ev.get(1).get("details").toString()).contains("产品销售");
        String auditJson = ok(mvc.perform(get("/api/audit").param("q", "修改部门和职责").header("Authorization", "Bearer " + admin))).toString();
        assertThat(auditJson).contains("viewer1").contains("在用");

        // 导出
        mvc.perform(get("/api/reports/org-structure").header("Authorization", "Bearer " + qa)).andExpect(status().isOk());
    }
}
