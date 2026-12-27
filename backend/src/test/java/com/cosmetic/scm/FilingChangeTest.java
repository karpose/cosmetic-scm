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
import com.cosmetic.scm.domain.FilingReviewSubject;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.qms.GmpEvidenceService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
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

/** 注册备案的变更事项、填报的生产企业、延续和注销（V81）。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-filing-change;MODE=MySQL;DB_CLOSE_DELAY=-1")
class FilingChangeTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired PlmSteps plm;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;
    @Autowired JdbcTemplate jdbc;
    @Autowired GmpEvidenceService evidence;

    private String qa;
    private String qso;
    private String prod;
    private long a3;
    private long own;
    private static int seq;

    @BeforeEach
    void logins() throws Exception {
        qa = login("qa1");
        qso = login("qso1");
        prod = login("prod1");
        a3 = id("partner", "OEM-A3");
        own = jdbc.queryForObject("select min(id) from partner where kind = 'OWN_FACTORY'", Long.class);
    }

    private long id(String table, String code) {
        return jdbc.queryForObject("select id from " + table + " where code = ?", Long.class, code);
    }

    private String login(String u) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", u, "password", u.equals("admin") ? "Admin@123456" : PWD)))).andExpect(status().isOk())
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

    /** 有签批过的配方、没有备案的新成品。 */
    private long product() throws Exception {
        String admin = login("admin");
        String code = "FG-FC-" + ++seq;
        long fg = ok(call(admin, "/api/items", Map.of("code", code, "name", "变更测试" + seq, "itemType", "FG", "unit", "瓶", "shelfMonths", 36, "netG", 30))).get("id").asLong();
        long rm = id("item", "RM-SQU-005");
        ok(mvc.perform(put("/api/boms/" + fg).header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("lines", List.of(Map.of("itemId", rm, "qtyPer", new BigDecimal("0.001"), "supplyMode", "BRAND")))))));
        plm.approveFirst();
        return fg;
    }

    private Map<String, Object> filing(long fg, String type, String kind, List<?> changes, List<Long> factories) {
        Map<String, Object> m = new HashMap<>(Map.of("fgItemId", fg, "filingType", type, "applyKind", kind));
        m.put("changes", changes);
        m.put("factoryIds", factories);
        return m;
    }

    private static List<Map<String, Object>> change(String item) {
        return List.of(Map.of("item", item, "detail", "由甲改成乙"));
    }

    private long submitted(Map<String, Object> body) throws Exception {
        long id = ok(call(qa, "/api/plm/filings", body)).get("id").asLong();
        plm.attach(OwnerType.PRODUCT_FILING, id);
        ok(call(qso, "/api/plm/filings/" + id + "/review", FilingSteps.allPass(FilingReviewSubject.FILING, PWD)));
        ok(call(qa, "/api/plm/filings/" + id + "/submit", Map.of("submittedDate", time.today().toString())));
        return id;
    }

    private JsonNode complete(long id, String no, LocalDate filed, LocalDate expiry) throws Exception {
        return ok(tryComplete(id, no, filed, expiry));
    }

    private ResultActions tryComplete(long id, String no, LocalDate filed, LocalDate expiry) throws Exception {
        Map<String, Object> m = new HashMap<>(Map.of("filingNo", no, "filedDate", filed.toString()));
        m.put("expiryDate", expiry == null ? null : expiry.toString());
        return call(qa, "/api/plm/filings/" + id + "/complete", m);
    }

    private JsonNode view(long fg, long id) throws Exception {
        for (JsonNode f : read(qa, "/api/plm/filings")) {
            if (f.get("id").asLong() == id) {
                assertThat(f.get("fgItemId").asLong()).isEqualTo(fg);
                return f;
            }
        }
        throw new AssertionError("没有 " + id);
    }

    private ResultActions order(long fg, long factory) throws Exception {
        return call(prod, "/api/mfg-orders", Map.of("factoryId", factory, "fgItemId", fg, "plannedQty", 10, "plannedDate", time.today().plusDays(5).toString()));
    }

    private JsonNode readiness(long fg, long factory, String key) throws Exception {
        for (JsonNode c : read(prod, "/api/mfg-orders/readiness?factoryId=" + factory + "&fgItemId=" + fg).get("checks")) {
            if (key.equals(c.get("key").asText())) {
                return c;
            }
        }
        return null;
    }

    private String todos(String t) throws Exception {
        return read(t, "/api/dashboard").get("todos").toString();
    }

    @Test
    void masterCannotOverridePendingRegistration() throws Exception {
        long fg = product();
        ok(call(qa, "/api/plm/filings", filing(fg, "SPECIAL", "INITIAL", null, List.of(a3))));
        String admin = login("admin");
        JsonNode item = read(admin, "/api/items");
        var row = java.util.stream.StreamSupport.stream(item.spliterator(), false)
                .filter(i -> i.get("id").asLong() == fg).findFirst().orElseThrow();
        ((com.fasterxml.jackson.databind.node.ObjectNode) row).put("filingNo", "历史备案测试");
        rejected(mvc.perform(put("/api/items/" + fg).header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(row))), "在办的注册备案");
        rejected(order(fg, a3), "注册还没有完成");
    }

    @Test
    void olderInitialDoesNotReplaceCurrentNumber() throws Exception {
        long fg = product();
        long a = submitted(filing(fg, "GENERAL", "INITIAL", null, List.of(a3)));
        complete(a, "现行A", time.today(), null);
        long b = submitted(filing(fg, "GENERAL", "INITIAL", null, List.of(own)));
        complete(b, "历史B", time.today().minusDays(10), null);
        assertThat(view(fg, a).get("current").asBoolean()).isTrue();
        assertThat(view(fg, b).get("current").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("select filing_no from item where id=?", String.class, fg)).isEqualTo("现行A");
    }

    @Test
    void applicationsMustSayWhatChangesAndWhichFactories() throws Exception {
        long fg = product();
        rejected(call(qa, "/api/plm/filings", filing(fg, "GENERAL", "CHANGE", change("LABEL"), null)), "没有已完成的注册备案");
        rejected(call(qa, "/api/plm/filings", filing(fg, "GENERAL", "INITIAL", null, null)), "填报的生产企业");
        rejected(call(qa, "/api/plm/filings", filing(fg, "GENERAL", "INITIAL", change("LABEL"), List.of(a3))), "只有申请变更");
        rejected(call(qa, "/api/plm/filings", filing(fg, "GENERAL", "INITIAL", null, List.of(id("partner", "SUP-HC")))), "不是生产方");
        complete(submitted(filing(fg, "GENERAL", "INITIAL", null, List.of(a3))), "备案FC-1", time.today(), null);

        rejected(call(qa, "/api/plm/filings", filing(fg, "GENERAL", "CHANGE", null, null)), "变更哪些事项");
        rejected(call(qa, "/api/plm/filings", filing(fg, "GENERAL", "CHANGE", change("FACTORY"), null)), "变更后的全部生产企业");
        rejected(call(qa, "/api/plm/filings", filing(fg, "GENERAL", "CHANGE", change("LABEL"), List.of(own))), "要改生产企业的");
        rejected(call(qa, "/api/plm/filings", filing(fg, "SPECIAL", "CHANGE", change("LABEL"), null)), "类型要一致");
        rejected(call(qa, "/api/plm/filings", filing(fg, "GENERAL", "RENEWAL", null, null)), "只有特殊化妆品注册证要延续");

        // 退回后可以改事项和生产企业
        long id = ok(call(qa, "/api/plm/filings", filing(fg, "GENERAL", "CHANGE", change("LABEL"), null))).get("id").asLong();
        rejected(call(qa, "/api/plm/filings/" + id + "/content", Map.of("changes", change("FACTORY"), "factoryIds", List.of(a3, own))), "不能修改内容");
        ok(call(qso, "/api/plm/filings/" + id + "/review", FilingSteps.review(FilingReviewSubject.FILING, PWD, List.of(com.cosmetic.scm.domain.FilingReviewItem.LABEL))));
        JsonNode f = ok(call(qa, "/api/plm/filings/" + id + "/content", Map.of("changes", change("FACTORY"), "factoryIds", List.of(a3, own))));
        assertThat(f.get("changes")).hasSize(1);
        assertThat(f.get("factories")).hasSize(2);
        rejected(call(qa, "/api/plm/filings", filing(fg, "GENERAL", "CHANGE", change("FACTORY"), List.of(own))), "还有一条变更生产企业的登记在办");

        // 变更内容可能写到配方，不给销售看
        for (JsonNode v : read(login("sales1"), "/api/plm/filings")) {
            v.get("changes").forEach(c -> assertThat(c.get("detail").isNull()).isTrue());
        }
    }

    @Test
    void ordinaryProductMayBeMadeButNotReleasedUntilTheFactoryIsAdded() throws Exception {
        // 示例里精华液待上市放行的一批是禾川做的，备案登记了禾川
        Map<String, Object> batch = jdbc.queryForMap("select b.id, b.item_id, b.partner_id from batch b join item i on i.id = b.item_id where b.status = 'PENDING_RELEASE' and i.code = 'FG-SER-001'");
        long serum = ((Number) batch.get("item_id")).longValue();
        long current = jdbc.queryForObject("select id from product_filing where fg_item_id = ? and status = 'FILED'", Long.class, serum);
        String url = "/api/plm/filings/" + current + "/factories";
        call(qa, url, Map.of("factoryIds", List.of(own), "reason", "核对", "password", PWD)).andExpect(status().isForbidden());
        rejected(call(qso, url, Map.of("factoryIds", List.of(own), "reason", "核对", "password", "wrong")), "签批密码不正确");
        assertThat(readiness(serum, a3, "FILING_FACTORY").get("ok").asBoolean()).isTrue();

        ok(call(qso, url, Map.of("factoryIds", List.of(own), "reason", "测试", "password", PWD)));
        assertThat(jdbc.queryForObject("select detail from audit_log where action = '更正备案生产企业' order by id desc limit 1", String.class)).contains("禾川").contains("→");
        assertThat(readiness(serum, a3, "FILING_FACTORY").get("gate").asText()).isEqualTo("RELEASE");
        long mo = ok(order(serum, a3)).get("id").asLong();
        assertThat(jdbc.queryForObject("select detail from audit_log where action = '新建委托单' order by id desc limit 1", String.class)).contains("不在备案填报的生产企业里");
        assertThat(todos(qa)).contains("生产方不在备案的生产企业里");
        assertThat(evidence.evidence(time.today().minusYears(1), time.today()).stream().filter(e -> e.itemNo() == 2).findFirst().orElseThrow().toString()).contains("填报的生产企业里");
        Map<String, Object> release = Map.ofEntries(Map.entry("decision", "RELEASED"), Map.entry("reportNo", "QC-FC"), Map.entry("note", "放行"), Map.entry("oemReleaseReviewed", true),
                Map.entry("inspectionPassed", true), Map.entry("recordsComplete", true), Map.entry("consistentWithFiling", true), Map.entry("retainQty", 6), Map.entry("retainLocation", "留样室"),
                Map.entry("password", PWD));
        String releaseUrl = releaseUrlOf(((Number) batch.get("id")).longValue());
        rejected(call(qso, releaseUrl, release), "填报的生产企业里，不能上市放行");

        // 补上禾川，变更之后又去掉：这批是变更前生产的，照样能放行
        ok(call(qso, url, Map.of("factoryIds", List.of(a3), "reason", "测试", "password", PWD)));
        jdbc.update("update product_filing set filed_date = ? where id = ?", time.today().minusYears(1), current);
        ok(call(prod, "/api/mfg-orders/" + mo + "/cancel", Map.of("reason", "测试")));
        long moved = submitted(filing(serum, "GENERAL", "CHANGE", change("FACTORY"), List.of(own)));
        complete(moved, "备案FC-S2", time.today(), null);
        assertThat(view(serum, moved).get("current").asBoolean()).isTrue();
        assertThat(view(serum, current).get("current").asBoolean()).isFalse();
        rejected(call(qso, url, Map.of("factoryIds", List.of(a3), "reason", "测试", "password", PWD)), "只能登记现行");
        ok(call(qso, releaseUrl, release));
    }

    private static String releaseUrlOf(long batchId) {
        return "/api/quality/batches/" + batchId + "/market-release";
    }

    @Test
    void specialProductChangesRenewalAndCancellation() throws Exception {
        long fg = product();
        LocalDate today = time.today();
        LocalDate expiry = today.plusDays(100);
        long first = submitted(filing(fg, "SPECIAL", "INITIAL", null, List.of(a3)));
        rejected(order(fg, a3), "注册还没有完成");
        complete(first, "国妆特字FC1", today.minusYears(4), expiry);

        // 不在注册证上的生产方不能下单
        assertThat(readiness(fg, own, "FILING_FACTORY").get("gate").asText()).isEqualTo("ORDER");
        rejected(order(fg, own), "填报的生产企业里，不能下生产单");
        assertThat(view(fg, first).get("renewal").get("state").asText()).isEqualTo("OPEN");
        assertThat(todos(qa)).contains("可以申请延续");

        // 变更和延续同时在办：先登记的后完成，也按完成的先后算现行的
        long renewal = submitted(filing(fg, "SPECIAL", "RENEWAL", null, null));
        long change = submitted(filing(fg, "SPECIAL", "CHANGE", change("FACTORY"), List.of(a3, own)));
        assertThat(view(fg, first).get("renewal").get("text").asText()).contains("已提交");
        rejected(tryComplete(change, "国妆特字FC1", today.minusYears(5), null), "不能早于现行这条");
        // 变更不改变有效期，填了也按原来的
        assertThat(complete(change, "国妆特字FC1", today, today.plusYears(9)).get("expiryDate").asText()).isEqualTo(expiry.toString());
        rejected(tryComplete(renewal, "国妆特字FC2", today, expiry), "晚于原来的");
        JsonNode renewed = complete(renewal, "国妆特字FC2", today, expiry.plusYears(5));
        assertThat(renewed.get("current").asBoolean()).isTrue();
        assertThat(renewed.get("factories")).hasSize(2);
        assertThat(renewed.get("renewal").get("state").asText()).isEqualTo("EARLY");
        assertThat(todos(qa)).doesNotContain("国妆特字FC1");
        long mo = ok(order(fg, own)).get("id").asLong();

        // 注销
        String url = "/api/plm/products/" + fg + "/cancel-filing";
        Map<String, Object> cancel = Map.of("kind", "VOLUNTARY", "cancelledOn", today.toString(), "reason", "停产", "password", PWD);
        call(qa, url, cancel).andExpect(status().isForbidden());
        rejected(call(qso, url, cancel), "没完工的生产单");
        ok(call(prod, "/api/mfg-orders/" + mo + "/cancel", Map.of("reason", "停产")));
        long open = ok(call(qa, "/api/plm/filings", filing(fg, "SPECIAL", "CHANGE", change("LABEL"), null))).get("id").asLong();
        rejected(call(qso, url, cancel), "还有变更或延续在办");
        ok(call(qa, "/api/plm/filings/" + open + "/withdraw", Map.of("reason", "停产")));
        assertThat(ok(call(qso, url, cancel)).get("status").asText()).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("select count(*) from product_filing where fg_item_id = ? and status = 'CANCELLED'", Long.class, fg)).isEqualTo(3);
        rejected(call(qso, url, cancel), "没有现行的注册备案");
        rejected(order(fg, own), "已经注销，不能下生产单");
        assertThat(readiness(fg, own, "FILING").get("gate").asText()).isEqualTo("ORDER");
        assertThat(readiness(fg, own, "FILING_FACTORY")).isNull();
        rejected(call(qa, "/api/plm/filings", filing(fg, "SPECIAL", "CHANGE", change("LABEL"), null)), "没有已完成的注册备案");
        // 编号留着给以前的批次用，但不能改编号绕过去
        assertThat(jdbc.queryForObject("select filing_no from item where id = ?", String.class, fg)).isEqualTo("国妆特字FC2");

        // 重新注册
        long again = submitted(filing(fg, "SPECIAL", "INITIAL", null, List.of(own)));
        rejected(order(fg, own), "注册还没有完成");
        complete(again, "国妆特字FC3", today, today.plusYears(5));
        ok(order(fg, own));
    }
}
