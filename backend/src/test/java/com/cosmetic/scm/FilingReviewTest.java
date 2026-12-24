package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import com.cosmetic.scm.domain.FilingReviewItem;
import com.cosmetic.scm.domain.FilingReviewSubject;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 注册备案资料提交前审核和普通化妆品年度报告。会改备案日期、影响总览和自查，用单独的库。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-filing-review;MODE=MySQL;DB_CLOSE_DELAY=-1")
class FilingReviewTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired PlmSteps plm;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;
    @Autowired JdbcTemplate jdbc;
    @Autowired GmpEvidenceService evidence;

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

    private long itemId(String code) {
        return jdbc.queryForObject("select id from item where code = ?", Long.class, code);
    }

    private GmpEvidenceService.Evidence item4(LocalDate from, LocalDate to) {
        return evidence.evidence(from, to).stream().filter(e -> e.itemNo() == 4).findFirst().orElseThrow();
    }

    @Test
    void filingMustPassQsoReviewBeforeSubmission() throws Exception {
        String admin = login("admin", "Admin@123456");
        String qa = login("qa1", PWD);
        String qso = login("qso1", PWD);
        String today = time.today().toString();
        long fg = itemId("FG-CRM-002");
        long rm = itemId("RM-SQU-005");
        Map<String, Object> draftBody = Map.of("changeNote", "调整角鲨烷", "lines", List.of(Map.of("itemId", rm, "qtyPer", new BigDecimal("0.006"), "supplyMode", "BRAND")));
        long draft = ok(call(admin, "/api/plm/formulas/" + fg + "/draft", draftBody)).get("id").asLong();

        call(qa, "/api/plm/filings", Map.of("fgItemId", fg, "filingType", "GENERAL", "formulaVersionId", draft)).andExpect(status().isBadRequest());
        JsonNode f = ok(call(qa, "/api/plm/filings", Map.of("fgItemId", fg, "filingType", "GENERAL", "formulaVersionId", draft, "applyKind", "CHANGE", "changes", FilingSteps.formulaChange())));
        assertThat(f.get("status").asText()).isEqualTo("REVIEWING");
        String url = "/api/plm/filings/" + f.get("id").asLong();
        assertThat(todos(qso)).contains("备案资料待审核");

        // 没审核不能登记提交，也不能直接登记完成
        rejected(call(qa, url + "/submit", Map.of("submittedDate", today)), "审核通过后才能提交");
        rejected(call(qa, url + "/complete", Map.of("filingNo", "X", "filedDate", today)), "不能登记完成");
        assertThat(read(qso, url + "/review-facts").toString()).contains("产品安全评估").contains("草稿");

        // 只有质量安全负责人能审核；漏项、没写整改内容、密码不对都不行
        call(qa, url + "/review", FilingSteps.allPass(FilingReviewSubject.FILING, PWD)).andExpect(status().isForbidden());
        rejected(call(qso, url + "/review", FilingSteps.allPass(FilingReviewSubject.FILING, "wrong")), "签批密码不正确");
        rejected(call(qso, url + "/review", Map.of("items", List.of(Map.of("item", "NAME", "result", "PASS")), "password", PWD)), "还有项目没审核");
        Map<String, Object> noNote = new HashMap<>(FilingSteps.allPass(FilingReviewSubject.FILING, PWD));
        noNote.put("items", java.util.stream.Stream.of(FilingReviewItem.values()).filter(i -> i.getSubject() == FilingReviewSubject.FILING)
                .map(i -> Map.of("item", i.name(), "result", i == FilingReviewItem.EFFICACY ? "NA" : "PASS")).toList());
        rejected(call(qso, url + "/review", noNote), "为什么不适用");

        // 没上传资料不能审核通过，退回不受限制
        rejected(call(qso, url + "/review", FilingSteps.allPass(FilingReviewSubject.FILING, PWD)), "还没有上传备案资料");
        // 有一项要整改就退回，整改情况留在那一轮上
        assertThat(ok(call(qso, url + "/review", FilingSteps.review(FilingReviewSubject.FILING, PWD, List.of(FilingReviewItem.LABEL)))).get("status").asText()).isEqualTo("REJECTED");
        rejected(call(qa, url + "/submit", Map.of("submittedDate", today)), "审核通过后才能提交");
        assertThat(todos(qa)).contains("备案资料待整改");
        ok(call(qa, url + "/resubmit", Map.of("fixNote", "标签已改成新成分表")));
        plm.attach(com.cosmetic.scm.domain.OwnerType.PRODUCT_FILING, f.get("id").asLong());
        assertThat(ok(call(qso, url + "/review", FilingSteps.allPass(FilingReviewSubject.FILING, PWD))).get("status").asText()).isEqualTo("APPROVED");
        JsonNode rounds = read(qa, url + "/reviews");
        assertThat(rounds).hasSize(2);
        assertThat(rounds.get(0).get("fixNote").asText()).isEqualTo("标签已改成新成分表");
        assertThat(rounds.get(0).get("items").toString()).contains("产品标签要改");

        // 日期不能早于审核；审核后草稿又改了要重新审核
        rejected(call(qa, url + "/submit", Map.of("submittedDate", time.today().minusDays(1).toString())), "不能早于审核通过");
        mvc.perform(put("/api/plm/versions/" + draft).header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("changeNote", "再调", "lines", List.of(Map.of("itemId", rm, "qtyPer", new BigDecimal("0.007"), "supplyMode", "BRAND"))))))
                .andExpect(status().isOk());
        rejected(call(qa, url + "/submit", Map.of("submittedDate", today)), "重新送审");
        ok(call(qa, url + "/reopen", Map.of("reason", "配方又调整了")));
        ok(call(qso, url + "/review", FilingSteps.allPass(FilingReviewSubject.FILING, PWD)));
        assertThat(ok(call(qa, url + "/submit", Map.of("submittedDate", today))).get("reviewedBy").asText()).isEqualTo("qso1");
        ok(call(qa, url + "/complete", Map.of("filingNo", "备案FR-1", "filedDate", today)));

        // 自己送审的不能自己审
        long mine = ok(call(qso, "/api/plm/filings", Map.of("fgItemId", fg, "filingType", "GENERAL", "applyKind", "CHANGE", "changes", FilingSteps.formulaChange()))).get("id").asLong();
        rejected(call(qso, "/api/plm/filings/" + mine + "/review", FilingSteps.allPass(FilingReviewSubject.FILING, PWD)), "审核人不能是");
        ok(call(qa, "/api/plm/filings/" + mine + "/withdraw", Map.of("reason", "测试撤回")));

        // 自查：期间内提交的都有审核记录；V69 以前提交、没有审核记录的列出来
        LocalDate day = time.today();
        assertThat(item4(day, day).details()).noneMatch(d -> d.contains("资料审核记录"));
        LocalDate old = day.minusDays(40);
        jdbc.update("insert into product_filing (fg_item_id, filing_type, status, submitted_date, created_by, created_at) values (?, 'GENERAL', 'WITHDRAWN', ?, 'qa1', ?)", fg, old, old.atStartOfDay());
        assertThat(item4(old, old).details()).anyMatch(d -> d.contains("没有提交前的资料审核记录"));
    }

    @Test
    void annualReportIsReviewedAndOverdueOnesAreListed() throws Exception {
        String qa = login("qa1", PWD);
        String qso = login("qso1", PWD);
        LocalDate today = time.today();
        int year = today.getYear();
        long fg = itemId("FG-SER-001");
        // 主数据录入的备案没有日期，判断不了满没满一年
        assertThat(read(qa, "/api/plm/annual-reports").get("unknown").toString()).contains("FG-SER-001");
        // 编号里有年份的不用补：前年的要报，去年的要看日期，今年的不报，特殊化妆品不报
        String[] lists = {"due", "unknown"};
        Object[][] byNumber = {{"粤G妆网备字" + (year - 2) + "000001", true, false}, {"粤G妆网备字" + (year - 1) + "000001", false, true},
                {"粤G妆网备字" + year + "000001", false, false}, {"国妆特字" + (year - 2) + "0001", false, false}};
        for (Object[] c : byNumber) {
            jdbc.update("update product_filing set filing_no = ? where fg_item_id = ? and status = 'FILED'", c[0], fg);
            JsonNode ledger = read(qa, "/api/plm/annual-reports");
            for (int i = 0; i < 2; i++) {
                assertThat(ledger.get(lists[i]).toString().contains("FG-SER-001")).as(c[0] + " " + lists[i]).isEqualTo(c[i + 1]);
            }
        }
        // 补登一次日期，之后不能再改；特殊化妆品要有效期
        String dates = "/api/plm/filings/" + jdbc.queryForObject("select id from product_filing where fg_item_id = ? and status = 'FILED'", Long.class, fg) + "/dates";
        rejected(call(qa, dates, Map.of("filingType", "SPECIAL", "filedDate", LocalDate.of(year - 3, 6, 1).toString())), "请填写有效期");
        ok(call(qa, dates, Map.of("filingType", "GENERAL", "filedDate", LocalDate.of(year - 3, 6, 1).toString())));
        rejected(call(qa, dates, Map.of("filingType", "GENERAL", "filedDate", today.toString())), "还没有完成日期");
        assertThat(read(qa, "/api/plm/annual-reports").get("due").toString()).contains("FG-SER-001");
        assertThat(todos(qa)).contains("ANNUAL_REPORT_DUE");
        LocalDate deadline = LocalDate.of(year - 1, 3, 31);
        assertThat(item4(deadline, deadline).details()).anyMatch(d -> d.contains((year - 1) + " 年度报告"));

        Map<String, Object> body = Map.of("fgItemId", fg, "reportYear", year, "production", "上年生产 3 批", "compliance", "符合");
        String url = "/api/plm/annual-reports/" + ok(call(qa, "/api/plm/annual-reports", body)).get("id").asLong();
        rejected(call(qa, "/api/plm/annual-reports", body), "已经登记过");
        rejected(call(qa, url + "/submit", Map.of("submittedDate", today.toString())), "不能登记提交");
        call(qa, url + "/review", FilingSteps.allPass(FilingReviewSubject.ANNUAL, PWD)).andExpect(status().isForbidden());
        ok(call(qso, url + "/review", FilingSteps.review(FilingReviewSubject.ANNUAL, PWD, List.of(FilingReviewItem.ACCURACY))));
        ok(call(qa, url + "/resubmit", Map.of("production", "上年生产 2 批", "compliance", "符合", "fixNote", "批数已更正")));
        ok(call(qso, url + "/review", FilingSteps.allPass(FilingReviewSubject.ANNUAL, PWD)));
        assertThat(ok(call(qa, url + "/submit", Map.of("submittedDate", today.toString(), "receiptNo", "R-1"))).get("status").asText()).isEqualTo("SUBMITTED");
        assertThat(read(qa, "/api/plm/annual-reports").get("due").toString()).doesNotContain("FG-SER-001");

        // 录错的作废后可以重新登记
        ok(call(qso, url + "/void", Map.of("reason", "录错年度")));
        assertThat(read(qa, "/api/plm/annual-reports").get("due").toString()).contains("FG-SER-001");
        ok(call(qa, "/api/plm/annual-reports", body));
        assertThat(read(qa, "/api/plm/annual-reports/production-fact?fgItemId=" + fg + "&reportYear=" + (year + 1)).get("text").asText()).contains("批");
        mvc.perform(get("/api/reports/annual-reports").header("Authorization", "Bearer " + qa)).andExpect(status().isOk());
    }
}
