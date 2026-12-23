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

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.cosmetic.scm.audit.AuditRepository;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 委托方提供物料验收结果（检查要点委托生产版第 12 项第 2 点）：发给受托厂的每批品牌供料，受托厂在门户逐批确认收到结果，
 * 或由质量部门登记线下交接。会改示例数据，用单独的库。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-oem-result;MODE=MySQL;DB_CLOSE_DELAY=-1")
class OemResultTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static final String PORTAL = "/api/portal/oem/material-results";
    private static final String INTERNAL = "/api/oem-supply/results";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;
    @Autowired AuditRepository audits;

    private String login(String u, String p) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", u, "password", p)))).andExpect(status().isOk())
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

    private JsonNode row(JsonNode rows, String itemCode) {
        for (JsonNode r : rows) {
            if (itemCode.equals(r.get("itemCode").asText())) {
                return r;
            }
        }
        throw new AssertionError("没有 " + itemCode + "：" + rows);
    }

    private long itemId(String t, String code) throws Exception {
        for (JsonNode n : read(t, "/api/items")) {
            if (code.equals(n.get("code").asText())) {
                return n.get("id").asLong();
            }
        }
        throw new AssertionError(code);
    }

    private long partnerId(String t, String code) throws Exception {
        for (JsonNode n : read(t, "/api/partners")) {
            if (code.equals(n.get("code").asText())) {
                return n.get("id").asLong();
            }
        }
        throw new AssertionError(code);
    }

    private Long checkId;

    /** 同一时间只能有一份进行中的自查：建一次，之后每次重新读核对结果。 */
    private Map<Integer, JsonNode> evidence(String qa) throws Exception {
        LocalDate today = time.today();
        if (checkId == null) {
            checkId = ok(call(qa, "/api/qms/self-checks", Map.of("periodFrom", today.minusDays(30).toString(), "periodTo", today.toString())))
                    .get("check").get("id").asLong();
        }
        Map<Integer, JsonNode> byNo = new HashMap<>();
        read(qa, "/api/qms/self-checks/" + checkId + "/evidence").forEach(e -> byNo.put(e.get("itemNo").asInt(), e));
        return byNo;
    }

    private long auditCount(String action) {
        return audits.findAllByOrderByIdDesc(PageRequest.of(0, 500)).stream().filter(a -> action.equals(a.getAction())).count();
    }

    @Test
    void factoryConfirmsMaterialResultsBatchByBatch() throws Exception {
        String qa = login("qa1", PWD);
        String qso = login("qso1", PWD);
        String oem = login("oem1", PWD);
        String buyer = login("purchase1", PWD);
        long a3 = partnerId(qa, "OEM-A3");

        // 示例：禾川确认了一批，其余的在总览和自查第 12 项提醒
        JsonNode rows = read(qa, INTERNAL);
        List<JsonNode> pending = new java.util.ArrayList<>();
        rows.forEach(r -> {
            if (!r.get("acked").asBoolean()) {
                pending.add(r);
            }
        });
        assertThat(pending.size()).isGreaterThan(2);
        assertThat(rows.size()).isGreaterThan(pending.size());
        assertThat(pending).allSatisfy(r -> assertThat(r.get("releasedOn").isNull()).isFalse());
        // 受托厂代采的甘油不是品牌供料
        assertThat(rows.toString()).doesNotContain("RM-GLY-002");
        assertThat(read(qso, "/api/dashboard").get("todos").toString()).contains("受托厂没确认物料验收结果");
        assertThat(evidence(qa).get(12).get("details").toString()).contains("验收结果");

        // 门户只看得到本厂的，不含供应商名称和检验员
        JsonNode mine = read(oem, PORTAL);
        assertThat(mine.size()).isEqualTo(rows.size());
        assertThat(mine.toString()).doesNotContain("supplier").doesNotContain("inspector");
        mvc.perform(get(PORTAL).header("Authorization", "Bearer " + qa)).andExpect(status().isForbidden());
        mvc.perform(get(INTERNAL).header("Authorization", "Bearer " + oem)).andExpect(status().isForbidden());

        // 确认一批；重复确认不报错也不重复记
        long first = pending.get(0).get("batchId").asLong();
        long before = auditCount("受托厂确认物料验收结果");
        ok(call(oem, PORTAL + "/ack", Map.of("batchIds", List.of(first))));
        ok(call(oem, PORTAL + "/ack", Map.of("batchIds", List.of(first))));
        assertThat(auditCount("受托厂确认物料验收结果")).isEqualTo(before + 1);
        // 没发给本厂的批次（成品）当“不存在”，整个请求不生效
        long fg = -1;
        for (JsonNode b : read(qa, "/api/batches")) {
            if (b.get("itemCode").asText().startsWith("FG-")) {
                fg = b.get("id").asLong();
            }
        }
        long second = pending.get(1).get("batchId").asLong();
        call(oem, PORTAL + "/ack", Map.of("batchIds", List.of(second, fg))).andExpect(status().isNotFound());
        call(oem, PORTAL + "/ack", Map.of("batchIds", List.of())).andExpect(status().isBadRequest());

        // 线下交接：只给质量部门；已确认过的、不是发给这家的不能登记
        Map<String, Object> off = Map.of("factoryId", a3, "batchIds", List.of(second), "receiver", "禾川 QA 张三", "note", "随货报告签收");
        call(buyer, INTERNAL + "/acks", off).andExpect(status().isForbidden());
        call(qa, INTERNAL + "/acks", Map.of("factoryId", a3, "batchIds", List.of(first), "receiver", "张三"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("已经确认过")));
        call(qa, INTERNAL + "/acks", Map.of("factoryId", a3, "batchIds", List.of(fg), "receiver", "张三"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("没有发给")));
        call(qa, INTERNAL + "/acks", Map.of("factoryId", partnerId(qa, "SUP-HC"), "batchIds", List.of(second), "receiver", "张三"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("不是受托生产企业")));
        call(qa, INTERNAL + "/acks", Map.of("factoryId", a3, "batchIds", List.of(second))).andExpect(status().isBadRequest());
        ok(call(qa, INTERNAL + "/acks", off));

        // 其余的在门户一次确认完：待办消失，自查不再列
        List<Long> rest = pending.stream().skip(2).map(r -> r.get("batchId").asLong()).toList();
        ok(call(oem, PORTAL + "/ack", Map.of("batchIds", rest)));
        read(qa, INTERNAL).forEach(r -> assertThat(r.get("acked").asBoolean()).isTrue());
        assertThat(read(qso, "/api/dashboard").get("todos").toString()).doesNotContain("受托厂没确认物料验收结果");
        assertThat(evidence(qa).get(12).get("details").toString()).doesNotContain("验收结果没有确认");

        mvc.perform(get("/api/reports/oem-result-acks").header("Authorization", "Bearer " + qa)).andExpect(status().isOk());
    }
}
