package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.qms.GmpEvidenceService;
import com.cosmetic.scm.recall.RecallService;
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

/**
 * 召回补齐（GMP 第六十三条，检查要点委托生产版第 24 项）：向监管部门报告、停止生产和受托厂确认停产通知。
 * 发起的召回会冻结示例批次、影响总览和自查，用单独的库。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-recall-report;MODE=MySQL;DB_CLOSE_DELAY=-1")
class RecallReportStopTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;
    @Autowired JdbcTemplate jdbc;
    @Autowired RecallService recalls;
    @Autowired GmpEvidenceService evidence;

    @Test
    void reportStopAckLiftAndClose() throws Exception {
        String qso = login("qso1");
        String qa = login("qa1");
        String prod = login("prod1");
        String oem = login("oem1");
        // 禾川（oem1）还没完成的委托单和它的成品，以及这个成品已经发过货的批次
        Map<String, Object> mo = jdbc.queryForMap("select mo.id, mo.mo_no, mo.fg_item_id, mo.factory_id, mo.status from mfg_order mo join app_user u on u.partner_id = mo.factory_id"
                + " where u.username = 'oem1' and mo.mo_type = 'OEM' and mo.status in ('PLANNED','ISSUED') order by mo.id limit 1");
        Long moId = ((Number) mo.get("id")).longValue();
        Long fg = ((Number) mo.get("fg_item_id")).longValue();
        String batchNo = jdbc.queryForObject("select b.batch_no from batch b where b.item_id = ? and exists (select 1 from so_allocation a where a.batch_id = b.id)"
                + " order by b.id limit 1", String.class, fg);

        Map<String, Object> req = new HashMap<>();
        req.put("batchNo", batchNo);
        req.put("reason", "抽检微生物超标（测试）");
        req.put("password", PWD);
        req.put("stopProduction", true);
        JsonNode r = ok(call(qso, "/api/recalls", req));
        long id = r.get("id").asLong();
        assertThat(r.get("qualityIssue").asBoolean()).isTrue();
        assertThat(r.get("stopActive").asBoolean()).isTrue();
        assertThat(r.get("stopOrders").toString()).contains((String) mo.get("mo_no"));

        // 停产生效：不能新建生产单、不能发料
        call(prod, "/api/mfg-orders", Map.of("factoryId", mo.get("factory_id"), "fgItemId", fg, "plannedQty", 100))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("已停止生产")));
        if ("PLANNED".equals(mo.get("status"))) {
            call(prod, "/api/mfg-orders/" + moId + "/issue", Map.of())
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("不能发料")));
        }

        // 待办：没报告、受托厂没确认停产；自查第 24 项同样提示
        assertThat(recalls.reportGaps()).anyMatch(g -> g.recall().getId() == id && !g.closed());
        assertThat(recalls.pendingAcks()).anyMatch(a -> a.recall().getId() == id && a.order().getId().equals(moId));
        String item24 = item24();
        assertThat(item24).contains("还没登记向所在地省级药品监督管理部门的报告").contains("还没确认召回");

        // 受托厂门户：看到停产通知，不能回传“生产中”，确认一次
        JsonNode orders = read(oem, "/api/portal/oem/orders");
        JsonNode mine = find(orders, moId);
        assertThat(mine.get("recallStops").get(0).get("recallNo").asText()).isEqualTo(r.get("recallNo").asText());
        call(oem, "/api/portal/oem/orders/" + moId + "/progress", Map.of("stage", "PRODUCING"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("停止生产")));
        call(oem, "/api/portal/oem/orders/" + moId + "/recall-stops/999999/ack", Map.of()).andExpect(status().isNotFound());
        JsonNode acked = ok(call(oem, "/api/portal/oem/orders/" + moId + "/recall-stops/" + id + "/ack", Map.of("note", "已停线")));
        assertThat(acked.get("recallStops").get(0).get("ackedAt").isNull()).isFalse();
        call(oem, "/api/portal/oem/orders/" + moId + "/recall-stops/" + id + "/ack", Map.of())
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("已确认过")));
        assertThat(recalls.pendingAcks()).noneMatch(a -> a.recall().getId() == id && a.order().getId().equals(moId));

        // 关闭前要先登记报告；进行中不能登记总结；日期不能晚于今天
        r.get("notices").forEach(n -> {
            try {
                ok(call(qa, "/api/recalls/notices/" + n.get("id").asLong() + "/notify", Map.of("note", "电话通知")));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        call(qso, "/api/recalls/" + id + "/close", Map.of("conclusion", "回收完毕", "password", PWD))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("省级药品监督管理部门")));
        call(qa, "/api/recalls/" + id + "/reports", Map.of("kind", "SUMMARY", "reportDate", time.today().toString(), "authority", "某省药品监督管理局"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("关闭召回以后")));
        call(qa, "/api/recalls/" + id + "/reports", Map.of("kind", "PLAN", "reportDate", time.today().plusDays(1).toString(), "authority", "某省药品监督管理局"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("不能晚于今天")));
        call(prod, "/api/recalls/" + id + "/reports", Map.of("kind", "PLAN", "reportDate", time.today().toString(), "authority", "某省药品监督管理局"))
                .andExpect(status().isForbidden());
        JsonNode reported = ok(call(qa, "/api/recalls/" + id + "/reports",
                Map.of("kind", "PLAN", "reportDate", time.today().toString(), "authority", "某省药品监督管理局", "reportRef", "HZ-001")));
        assertThat(reported.get("reports").get(0).get("kindLabel").asText()).isEqualTo("召回计划");
        assertThat(recalls.reportGaps()).noneMatch(g -> g.recall().getId() == id);

        // 解除停产要质量安全负责人签批，解除后不再拦生产
        call(qa, "/api/recalls/" + id + "/lift-stop", Map.of("reason", "评估", "password", PWD)).andExpect(status().isForbidden());
        JsonNode lifted = ok(call(qso, "/api/recalls/" + id + "/lift-stop", Map.of("reason", "确认只涉及这一批，生产线已清洁消毒", "password", PWD)));
        assertThat(lifted.get("stopActive").asBoolean()).isFalse();
        call(qso, "/api/recalls/" + id + "/lift-stop", Map.of("reason", "再解除", "password", PWD))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("解除停产")));
        assertThat(find(read(oem, "/api/portal/oem/orders"), moId).get("recallStops")).isEmpty();

        // 关闭后要登记召回总结
        JsonNode closed = ok(call(qso, "/api/recalls/" + id + "/close", Map.of("conclusion", "回收完毕，回收品报废", "password", PWD)));
        assertThat(closed.get("statusLabel").asText()).isEqualTo("已关闭");
        assertThat(recalls.reportGaps()).anyMatch(g -> g.recall().getId() == id && g.closed());
        assertThat(item24()).contains("还没登记召回总结报告");
        ok(call(qso, "/api/recalls/" + id + "/reports", Map.of("kind", "SUMMARY", "reportDate", time.today().toString(), "authority", "某省药品监督管理局")));
        assertThat(recalls.reportGaps()).noneMatch(g -> g.recall().getId() == id);
        assertThat(item24()).doesNotContain(r.get("recallNo").asText() + "：");

        // 召回记录导出列齐法规要求的内容
        mvc.perform(get("/api/reports/recalls").header("Authorization", "Bearer " + qa)).andExpect(status().isOk());
    }

    @Test
    void nonQualityRecallClosesWithoutReportAndDoesNotStop() throws Exception {
        String qso = login("qso1");
        String qa = login("qa1");
        String batchNo = jdbc.queryForObject("select b.batch_no from batch b join item i on i.id = b.item_id where i.item_type = 'FG'"
                + " and exists (select 1 from so_allocation a where a.batch_id = b.id) and not exists (select 1 from recall r where r.batch_id = b.id and r.status = 'OPEN')"
                + " order by b.id desc limit 1", String.class);
        Map<String, Object> req = new HashMap<>();
        req.put("batchNo", batchNo);
        req.put("reason", "外箱标识印错（测试）");
        req.put("password", PWD);
        req.put("qualityIssue", false);
        req.put("stopProduction", false);
        JsonNode r = ok(call(qso, "/api/recalls", req));
        assertThat(r.get("stopActive").asBoolean()).isFalse();
        assertThat(r.get("stopOrders")).isEmpty();
        for (JsonNode n : r.get("notices")) {
            ok(call(qa, "/api/recalls/notices/" + n.get("id").asLong() + "/notify", Map.of()));
        }
        JsonNode closed = ok(call(qso, "/api/recalls/" + r.get("id").asLong() + "/close", Map.of("conclusion", "已换箱", "password", PWD)));
        assertThat(closed.get("statusLabel").asText()).isEqualTo("已关闭");
        assertThat(recalls.reportGaps()).noneMatch(g -> g.recall().getId() == r.get("id").asLong());
    }

    private String item24() {
        GmpEvidenceService.Evidence e = evidence.evidence(time.today().minusDays(30), time.today()).stream()
                .filter(x -> x.itemNo() == 24).findFirst().orElseThrow();
        return e.summary() + " " + String.join("\n", e.details());
    }

    private static JsonNode find(JsonNode orders, Long moId) {
        for (JsonNode o : orders) {
            if (o.get("id").asLong() == moId) return o;
        }
        throw new AssertionError("门户里没有委托单 " + moId);
    }

    private String login(String u) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", u, "password", PWD)))).andExpect(status().isOk())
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
}
