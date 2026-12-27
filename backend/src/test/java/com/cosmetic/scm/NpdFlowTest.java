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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 新品立项、试制和上市检查。
 * 用单独的库：这里建了成品、配方、标准，留在共用库里会影响上线检查和主线计数的用例。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-npd;MODE=MySQL;DB_CLOSE_DELAY=-1")
class NpdFlowTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired PlmSteps plm;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;

    private String login(String u) throws Exception {
        return login(u, PWD);
    }

    private String login(String u, String p) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", u, "password", p)))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("token").asText();
    }

    private ResultActions call(String t, String url, Object body) throws Exception {
        return mvc.perform(post(url).header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode ok(ResultActions r) throws Exception {
        return body(r.andExpect(status().isOk()));
    }

    private JsonNode read(String t, String url) throws Exception {
        return ok(mvc.perform(get(url).header("Authorization", "Bearer " + t)));
    }

    private Map<String, Object> project(String name, LocalDate target) {
        return Map.of("name", name, "category", "面霜", "filingType", "GENERAL", "claims", "保湿", "targetLaunch", target.toString());
    }

    private Map<String, Object> trial(String kind, Long versionId, String result) {
        Map<String, Object> m = new HashMap<>(Map.of("kind", kind, "trialDate", time.today().toString(), "result", result, "summary", "测试", "batchSize", "5 kg"));
        if (versionId != null) {
            m.put("formulaVersionId", versionId);
        }
        return m;
    }

    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    private boolean releaseReady(String token, long fg) throws Exception {
        for (JsonNode row : read(token, "/api/plm/readiness")) {
            if (row.get("fgItemId").asLong() == fg) {
                return row.get("readyForRelease").asBoolean();
            }
        }
        throw new AssertionError("missing product");
    }

    private String checks(JsonNode d) {
        StringBuilder sb = new StringBuilder();
        d.get("checks").forEach(c -> sb.append(c.get("title").asText()).append('=').append(c.get("ok").asBoolean()).append(';'));
        return sb.toString();
    }

    /** 建一个成品，配方生效，备案编号随主数据生成。 */
    private long[] product(String admin, String code) throws Exception {
        long m = ok(call(admin, "/api/items", Map.of("code", code + "-RM", "name", "原料" + code, "itemType", "RM", "unit", "kg", "banned", false, "active", true, "shelfMonths", 24))).get("id").asLong();
        long f = ok(call(admin, "/api/items", Map.of("code", code, "name", "成品" + code, "itemType", "FG", "unit", "瓶", "banned", false, "active", true, "shelfMonths", 24, "netG", 50, "filingNo", "备案" + code))).get("id").asLong();
        long pk = ok(call(admin, "/api/items", Map.of("code", code + "-PK", "name", "包材" + code, "itemType", "PK", "unit", "个", "banned", false, "active", true, "shelfMonths", 36))).get("id").asLong();
        mvc.perform(put("/api/boms/" + f).header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("lines", List.of(Map.of("itemId", m, "qtyPer", new BigDecimal("0.01"), "supplyMode", "BRAND"),
                        Map.of("itemId", pk, "qtyPer", BigDecimal.ONE, "supplyMode", "BRAND")))))).andExpect(status().isOk());
        plm.approveFirst();
        return new long[] {f, m, pk};
    }

    private long effectiveVersion(String t, long fg) throws Exception {
        for (JsonNode v : read(t, "/api/plm/formulas")) {
            if (v.get("fgItemId").asLong() == fg && "EFFECTIVE".equals(v.get("status").asText())) {
                return v.get("id").asLong();
            }
        }
        throw new AssertionError("no effective version");
    }

    @Test
    void projectNeedsApprovalAndLaunchNeedsEveryCheck() throws Exception {
        String admin = login("admin", "Admin@123456");
        String qa = login("qa1");
        String qso = login("qso1");
        LocalDate today = time.today();

        // 立项
        call(login("purchase1"), "/api/npd/projects", project("x", today.plusMonths(3))).andExpect(status().isForbidden());
        call(qa, "/api/npd/projects", project("x", today.minusDays(1))).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("不能早于今天")));
        JsonNode d = ok(call(qa, "/api/npd/projects", project("测试面霜", today.plusMonths(3))));
        long id = d.get("project").get("id").asLong();
        String base = "/api/npd/projects/" + id;
        assertThat(d.get("project").get("status").asText()).isEqualTo("PROPOSED");
        assertThat(read(admin, "/api/dashboard").get("todos").toString()).contains("新品立项待批准");
        // 没批准不能做事
        call(qa, base + "/trials", trial("LAB", null, "PASS")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("待立项审批")));
        call(qa, base + "/approve", Map.of()).andExpect(status().isForbidden());
        // 管理员不能批自己的
        long own = ok(call(admin, "/api/npd/projects", project("自己的", today.plusMonths(3)))).get("project").get("id").asLong();
        call(admin, "/api/npd/projects/" + own + "/approve", Map.of()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("申请人")));
        call(admin, "/api/npd/projects/" + own + "/reject", Map.of("note", "不做了")).andExpect(status().isOk());
        d = ok(call(admin, base + "/approve", Map.of()));
        assertThat(d.get("project").get("status").asText()).isEqualTo("ACTIVE");

        // 没关联成品：只有一项，没通过
        assertThat(checks(d)).isEqualTo("关联成品=false;");
        call(qa, base + "/submit", Map.of()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("关联成品")));
        // 中试要选版本，选版本要先关联成品
        call(qa, base + "/trials", trial("PILOT", null, "PASS")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("配方版本")));
        ok(call(login("prod1"), base + "/trials", trial("LAB", null, "ADJUST")));
        Map<String, Object> future = trial("LAB", null, "PASS");
        future.put("trialDate", today.plusDays(1).toString());
        call(qa, base + "/trials", future).andExpect(status().isBadRequest());

        // 关联成品：不是成品不行，别的项目占着也不行
        long[] pm = product(admin, "NPD-FG1");
        long fg = pm[0];
        call(qa, base + "/link", Map.of("fgItemId", pm[1])).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("不是成品")));
        d = ok(call(qa, base + "/link", Map.of("fgItemId", fg)));
        long other = ok(call(qa, "/api/npd/projects", project("另一个", today.plusMonths(3)))).get("project").get("id").asLong();
        ok(call(admin, "/api/npd/projects/" + other + "/approve", Map.of()));
        call(qa, "/api/npd/projects/" + other + "/link", Map.of("fgItemId", fg)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("已关联项目")));
        // 别的成品的配方版本不能用
        long[] pm2 = product(admin, "NPD-FG2");
        call(qa, base + "/trials", trial("PILOT", effectiveVersion(qa, pm2[0]), "PASS")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("不属于")));

        // 有配方、有备案，其余都没有
        assertThat(checks(d)).isEqualTo("关联成品=true;生效配方=true;备案或注册=true;安全评估和标签=false;检验报告=false;功效宣称评价=false;产品执行的标准=false;包材设计稿=false;稳定性依据=false;质量标准=false;中试通过=false;");
        long v1 = effectiveVersion(qa, fg);

        // 补齐：合规资料
        for (String type : List.of("SAFETY", "LABEL")) {
            long doc = ok(call(qa, "/api/compliance/docs", Map.of("fgItemId", fg, "docType", type, "title", type, "evaluator", "测试", "docDate", today.toString()))).get("id").asLong();
            plm.attach(com.cosmetic.scm.domain.OwnerType.COMPLIANCE_DOC, doc);
            ok(call(qso, "/api/compliance/docs/" + doc + "/approve", Map.of("password", PWD)));
        }
        // 检验报告和功效依据：只登记了宣称不够，要有签批过的
        mvc.perform(put("/api/compliance/products/" + fg + "/claims").header("Authorization", "Bearer " + qa).contentType(MediaType.APPLICATION_JSON)
                .content("{\"claims\":[{\"claim\":\"CLEANSING\"}]}")).andExpect(status().isOk());
        assertThat(read(qa, base).get("checks").toString()).contains("功效宣称评价\",\"ok\":true").contains("检验报告\",\"ok\":false");
        long factory = 0;
        for (JsonNode x : read(qa, "/api/partners")) {
            if ("OEM".equals(x.get("kind").asText())) {
                factory = x.get("id").asLong();
            }
        }
        long report = ok(call(qa, "/api/compliance/docs", Map.of("fgItemId", fg, "docType", "TEST_REPORT", "title", "备案检验", "evaluator", "测试", "docDate", today.toString(),
                "evidence", Map.of("factoryId", factory, "sampleLot", "L1", "tests", List.of("MICRO_CHEM", "TOXICOLOGY").stream().map(x -> Map.of("category", x, "outcome", "PASS",
                        "labKind", "REGISTERED", "labName", "机构", "reportNo", x, "reportDate", today.toString())).toList())))).get("id").asLong();
        plm.attach(com.cosmetic.scm.domain.OwnerType.COMPLIANCE_DOC, report);
        ok(call(qso, "/api/compliance/docs/" + report + "/approve", Map.of("password", PWD)));
        // 稳定性：支持 24 个月，等于标的保质期
        JsonNode st = ok(call(qa, "/api/stability/studies", Map.of("fgItemId", fg, "studyType", "LONG_TERM", "sampleRef", "中试样品", "condition", "测试", "startDate", today.toString(),
                "timepoints", List.of(Map.of("months", 0, "days", 0)), "tests", List.of(Map.of("name", "外观")))));
        String sid = "/api/stability/studies/" + st.get("study").get("id").asLong();
        ok(call(qa, sid + "/pulls/" + st.get("pulls").get(0).get("id").asLong() + "/record", Map.of("doneDate", today.toString(),
                "results", List.of(Map.of("testId", st.get("tests").get(0).get("id").asLong(), "text", "正常", "passed", true)))));
        ok(call(qa, sid + "/conclude", Map.of("conclusion", "测试", "supportedMonths", 24)));
        ok(call(qso, sid + "/approve", Map.of("password", PWD)));
        // 质量标准
        long spec = ok(call(qa, "/api/quality/specs", Map.of("itemId", fg, "changeNote", "首版", "lines", List.of(Map.of("name", "外观", "factoryTest", true))))).get("id").asLong();
        ok(call(qso, "/api/quality/specs/" + spec + "/approve", Map.of("password", PWD)));
        // 产品执行的标准：签批了，还要登记到主数据带出来的那条备案上
        long standard = ok(call(qa, "/api/plm/standards", Map.of("fgItemId", fg, "formulaVersionId", v1, "ingredients", List.of(Map.of("itemId", pm[1], "purpose", "保湿")),
                "processSummary", "混合", "usageMethod", "涂抹", "storageCondition", "阴凉", "shelfMonths", 24, "changeNote", "首版", "lines", List.of(
                        Map.of("section", "SENSORY", "name", "外观", "criteria", "正常"),
                        Map.of("section", "MICRO_CHEM", "name", "微生物", "criteria", "符合", "measures", List.of("FULL_TEST")))))).get("id").asLong();
        ok(call(qso, "/api/plm/standards/" + standard + "/approve", Map.of("password", PWD)));
        assertThat(read(qa, base).get("checks").toString()).contains("还没有登记填报的是哪一版");
        for (JsonNode x : read(qa, "/api/plm/filings")) {
            if (x.get("fgItemId").asLong() == fg) {
                ok(call(qso, "/api/plm/filings/" + x.get("id").asLong() + "/standard", Map.of("standardId", standard, "reason", "按备案资料", "password", PWD)));
            }
        }
        // 包材设计稿：提交了还不算，批准后才算
        long art = ok(call(qa, "/api/artworks", Map.of("makerMark", "NONE", "pkItemId", pm[2], "fgItemId", fg, "changeNote", "首版"))).get("id").asLong();
        assertThat(read(qa, base).get("checks").toString()).contains("配方里的包材还没有已批准的设计稿");
        mvc.perform(multipart("/api/attachments").file(new MockMultipartFile("file", "art.pdf", "application/pdf", "%PDF-1.4 art".getBytes(StandardCharsets.UTF_8)))
                .param("ownerType", "LABEL_ARTWORK").param("ownerId", String.valueOf(art)).header("Authorization", "Bearer " + qa)).andExpect(status().isOk());
        ok(call(qso, "/api/artworks/" + art + "/approve", LabelSteps.approve(PWD)));
        assertThat(read(qa, base).get("checks").toString()).contains("包材NPD-FG1 第 1 版 已批准");
        // 中试不通过不算
        ok(call(qa, base + "/trials", trial("PILOT", v1, "FAIL")));
        d = read(qa, base);
        assertThat(checks(d)).endsWith("中试通过=false;");
        assertThat(d.get("ready").asBoolean()).isFalse();
        d = ok(call(qa, base + "/trials", trial("PILOT", v1, "PASS")));
        assertThat(d.get("ready").asBoolean()).isTrue();
        assertThat(d.get("trials").get(0).get("versionNo").asInt()).isEqualTo(1);

        // 升级前无摘要的记录只认在配方签批后登记的，不能用当前内容倒推旧草稿。
        jdbc.update("update npd_trial set formula_digest=null, recorded_at=? where project_id=?", today.minusDays(5).atStartOfDay(), id);
        assertThat(checks(read(qa, base))).endsWith("中试通过=false;");
        jdbc.update("update npd_trial set recorded_at=? where project_id=?", time.now().plusSeconds(1), id);
        assertThat(checks(read(qa, base))).endsWith("中试通过=true;");

        // 资料齐全时，过期证件仍然不能在产品就绪矩阵中显示为就绪。
        assertThat(releaseReady(qa, fg)).isTrue();
        jdbc.update("update product_filing set filing_type='SPECIAL', expiry_date=? where fg_item_id=?", today.minusDays(1), fg);
        assertThat(releaseReady(qa, fg)).isFalse();
        jdbc.update("update product_filing set filing_type='GENERAL', expiry_date=null where fg_item_id=?", fg);

        String work = base + "/development";
        var task = Map.of("kind","MILESTONE","title","中试验收","ownerName","研发部","startOn",today.toString(),"dueOn",today.toString());
        call(qa, work, task).andExpect(status().isOk());
        long taskId = read(qa,work).at("/entries/0/id").asLong();
        call(qa,base+"/submit",Map.of()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message",containsString("研发计划")));
        call(qa,work+"/"+taskId,Map.of("note","完成","accept",true)).andExpect(status().isOk());
        call(qa,work+"/"+taskId,Map.of("note","重复","accept",true)).andExpect(status().isBadRequest());
        var cost = Map.of("kind","COST","title","实验费","amount",120);
        call(qa,work,cost).andExpect(status().isBadRequest());
        call(admin,work,cost).andExpect(status().isOk());
        assertThat(read(qa,work).toString()).doesNotContain("实验费");
        assertThat(read(admin,work).toString()).contains("实验费");
        long trialId = d.at("/trials/0/id").asLong();
        var sample = Map.of("kind","SAMPLE","title","送审样品","ownerName","质量部","trialId",trialId,"startOn",today.toString(),"dueOn",today.toString());
        for (boolean pass : List.of(false,true)) {
            call(qa,work,sample).andExpect(status().isOk());
            long sampleId = read(qa,work).at("/entries/0/id").asLong();
            call(qa,base+"/submit",Map.of()).andExpect(status().isBadRequest());
            call(qso,work+"/"+sampleId,Map.of("note","核对结果","accept",pass,"password",PWD)).andExpect(status().isOk());
            assertThat(read(qa, base).get("ready").asBoolean()).isEqualTo(pass);
        }

        // 提交、批准：只给 QSO，不能是提交人
        ok(call(qa, base + "/submit", Map.of()));
        assertThat(read(qso, "/api/dashboard").get("todos").toString()).contains("新品上市待批准");
        call(qa, base + "/launch", Map.of("password", PWD)).andExpect(status().isForbidden());
        call(qso, base + "/launch", Map.of("password", "wrong")).andExpect(status().isBadRequest());
        call(qso, base + "/launch-reject", Map.of("note", "再看看")).andExpect(status().isOk());
        ok(call(qso, base + "/submit", Map.of()));
        call(qso, base + "/launch", Map.of("password", PWD)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("提交人")));
        ok(call(qso, base + "/launch-reject", Map.of("note", "换人提交")));
        ok(call(qa, base + "/submit", Map.of()));

        // 提交后标签被作废：批准时重新检查，拦住
        String docs = read(qa, "/api/compliance/docs").toString();
        long label = 0;
        for (JsonNode x : read(qa, "/api/compliance/docs")) {
            if (x.get("fgItemId").asLong() == fg && "LABEL".equals(x.get("docType").asText())) {
                label = x.get("id").asLong();
            }
        }
        assertThat(docs).contains("LABEL");
        ok(call(qso, "/api/compliance/docs/" + label + "/void", Map.of("note", "标签改版")));
        call(qso, base + "/launch", Map.of("password", PWD)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("安全评估和标签")));
        long label2 = ok(call(qa, "/api/compliance/docs", Map.of("fgItemId", fg, "docType", "LABEL", "title", "新标签", "evaluator", "测试", "docDate", today.toString()))).get("id").asLong();
        plm.attach(com.cosmetic.scm.domain.OwnerType.COMPLIANCE_DOC, label2);
        ok(call(qso, "/api/compliance/docs/" + label2 + "/approve", Map.of("password", PWD)));
        d = ok(call(qso, base + "/launch", Map.of("password", PWD)));
        assertThat(d.get("project").get("status").asText()).isEqualTo("LAUNCHED");
        assertThat(d.get("project").get("launchedBy").asText()).isEqualTo("qso1");
        var history = read(qa,work).get("history");
        assertThat(history).hasSize(4);
        assertThat(history.get(0).get("evidence").asText()).contains("中试","设计稿","稳定性","样品确认");
        call(qa,work,task).andExpect(status().isBadRequest());
        // 上市后不能再改
        call(qa, base + "/trials", trial("LAB", null, "PASS")).andExpect(status().isBadRequest());
        call(admin, base + "/cancel", Map.of("note", "x")).andExpect(status().isBadRequest());
        // 已上市的成品也不能再被别的项目关联
        call(qa, "/api/npd/projects/" + other + "/link", Map.of("fgItemId", fg)).andExpect(status().isBadRequest());
    }

    @Test
    void reviewedPolicyTakesEffectAndRejectsStaleSignatures() throws Exception {
        String qa = login("qa1"), qso = login("qso1");
        String url = "/api/golive/plm/CHANGE_FOR_PROCESS";
        Map<String,Object> proposal = Map.of("enabled",true,"reason","工艺改版管控");
        call(qa,url,proposal).andExpect(status().isOk());
        call(qa,url,proposal).andExpect(status().isBadRequest());
        String id = jdbc.queryForObject("select request_id from plm_policy where policy_code='CHANGE_FOR_PROCESS'",String.class);
        call(qso,url+"/review",Map.of("requestId","expired","approve",true,"password",PWD)).andExpect(status().isBadRequest());
        call(qso,url+"/review",Map.of("requestId",id,"approve",true,"password",PWD)).andExpect(status().isOk());
        assertThat(read(qa,"/api/golive/plm").toString()).contains("APPROVED");
        assertThat(jdbc.queryForObject("select enforced from plm_policy where policy_code='CHANGE_FOR_PROCESS'",Boolean.class)).isTrue();
        call(qso,url,Map.of("enabled",false,"reason","关闭")).andExpect(status().isOk());
        String second = jdbc.queryForObject("select request_id from plm_policy where policy_code='CHANGE_FOR_PROCESS'",String.class);
        call(qso,url+"/review",Map.of("requestId",second,"approve",true,"password",PWD)).andExpect(status().isBadRequest());
    }

    @Test
    void cancelledProjectsFreeTheProduct() throws Exception {
        String admin = login("admin", "Admin@123456");
        String qa = login("qa1");
        LocalDate today = time.today();
        long id = ok(call(qa, "/api/npd/projects", project("会取消的", today))).get("project").get("id").asLong();
        ok(call(admin, "/api/npd/projects/" + id + "/approve", Map.of()));
        long fg = product(admin, "NPD-FG3")[0];
        ok(call(qa, "/api/npd/projects/" + id + "/link", Map.of("fgItemId", fg)));
        call(qa, "/api/npd/projects/" + id + "/cancel", Map.of("note", "x")).andExpect(status().isForbidden());
        ok(call(admin, "/api/npd/projects/" + id + "/cancel", Map.of("note", "方向调整")));
        long next = ok(call(qa, "/api/npd/projects", project("接手的", today.plusDays(1)))).get("project").get("id").asLong();
        ok(call(admin, "/api/npd/projects/" + next + "/approve", Map.of()));
        ok(call(qa, "/api/npd/projects/" + next + "/link", Map.of("fgItemId", fg)));
        assertThat(read(qa, "/api/npd/projects").toString()).contains("CANCELLED").contains("方向调整");
    }
}
