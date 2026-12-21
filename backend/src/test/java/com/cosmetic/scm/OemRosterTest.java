package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.oemcontract.OemContractService;
import com.cosmetic.scm.qms.GmpEvidenceService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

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

/** 受托生产企业名录和管理档案。单独用库，核对示例委托单及第 7 项从缺档到补齐的变化。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-oem-roster;MODE=MySQL;DB_CLOSE_DELAY=-1")
class OemRosterTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static final String BASE = "/api/oem-contracts";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;
    @Autowired JdbcTemplate db;
    @Autowired GmpEvidenceService evidence;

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

    private void upload(String t, String type, long id) throws Exception {
        mvc.perform(multipart("/api/attachments").file(new MockMultipartFile("file", "资料.pdf", "application/pdf", "%PDF-1.4 contract".getBytes(StandardCharsets.UTF_8)))
                .param("ownerType", type).param("ownerId", String.valueOf(id)).header("Authorization", "Bearer " + t)).andExpect(status().isOk());
    }


    private JsonNode item7(String token, long checkId) throws Exception {
        for (JsonNode e : read(token, "/api/qms/self-checks/" + checkId + "/evidence")) {
            if (e.get("itemNo").asInt() == 7) {
                return e;
            }
        }
        throw new AssertionError("缺第 7 项");
    }

    @Test
    void rosterCombinesProductsAndOrdersAndChecksArchivesPerFactory() throws Exception {
        String admin = login("admin", "Admin@123456");
        String qa = login("qa1", PWD);
        String qso = login("qso1", PWD);
        LocalDate today = time.today();
        String roster = BASE + "/roster";
        mvc.perform(get(roster).header("Authorization", "Bearer " + login("oem1", PWD))).andExpect(status().isForbidden());

        // 第 7 项还会合并制度覆盖，先让对应的制度生效。
        JsonNode doc = ok(call(qa, "/api/docs", Map.of("docCode", "SOP-OEM-7", "title", "受托生产企业遴选和审核",
                "category", "SOP", "ownerDept", "质量部", "reviewMonths", 24, "changeSummary", "首版", "procedures", List.of("OEM_SELECTION"))));
        long rev = doc.get("revisions").get(0).get("id").asLong();
        upload(qa, "DOC_REVISION", rev);
        ok(call(qso, "/api/docs/" + doc.get("doc").get("id").asLong() + "/revisions/" + rev + "/approve", Map.of("password", PWD)));

        // 待签批合同有附件也不算。面霜只有自产单，精华液有四张委托单。
        long contract = read(qa, BASE).get("contracts").get(0).get("id").asLong();
        upload(qa, "OEM_CONTRACT", contract);
        // 把已完工的单移到不同建单日，防止把计划日期当成建单日期，或把首末日期取反。
        db.update("update mfg_order set created_at = ? where mo_type = 'OEM' and status = 'COMPLETED'", today.minusDays(5).atStartOfDay());
        JsonNode before = read(qa, roster);
        assertThat(before.size()).isEqualTo(1);
        JsonNode serum = before.get(0);
        assertThat(serum.get("fgCode").asText()).isEqualTo("FG-SER-001");
        assertThat(serum.get("filingNo").asText()).isEqualTo("示例备案编号-0001");
        assertThat(serum.get("contracts").size()).isZero();
        assertThat(serum.get("archive").get("assessment").asBoolean()).isTrue();
        assertThat(serum.get("archive").get("signedScan").asBoolean()).isFalse();
        long factory = serum.get("factoryId").asLong();
        JsonNode mo = ok(call(admin, "/api/mfg-orders", Map.of("factoryId", factory, "fgItemId", serum.get("fgItemId").asLong(), "plannedQty", 100)));
        ok(call(admin, "/api/mfg-orders/" + mo.get("id").asLong() + "/cancel", Map.of("reason", "重复下单")));
        long check = ok(call(qa, "/api/qms/self-checks", Map.of("periodFrom", today.minusMonths(1).toString(),
                "periodTo", today.toString(), "scope", "全部委托生产产品"))).get("check").get("id").asLong();
        // 名录有缺项，但两个月前没有在做的委托单，不应报警。
        LocalDate earlier = today.minusMonths(2);
        assertThat(evidence.evidence(earlier, earlier).stream().filter(e -> e.itemNo() == 7).findFirst().orElseThrow().level()).isEqualTo("OK");
        JsonNode warning = item7(qso, check);
        assertThat(warning.get("level").asText()).isEqualTo("WARN");
        assertThat(warning.get("details").toString()).contains("禾川生物", "地址", "联系方式", "资质文件", "已签批合同扫描件");

        ok(call(qso, BASE + "/" + contract + "/approve", Map.of("checked", List.copyOf(OemContractService.CLAUSES.keySet()), "password", PWD)));
        upload(admin, "PARTNER", factory);
        for (JsonNode p : read(admin, "/api/partners")) {
            if (p.get("id").asLong() == factory) {
                ((ObjectNode) p).put("address", "测试路 7 号").put("contact", "测试联系人");
                ok(mvc.perform(put("/api/partners/" + factory).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(p))));
                break;
            }
        }

        JsonNode after = read(qa, roster);
        assertThat(after.size()).isEqualTo(2);
        for (JsonNode row : after) {
            assertThat(row.get("archive").get("complete").asBoolean()).isTrue();
            assertThat(row.get("contracts").size()).isEqualTo(1);
            if (row.get("fgCode").asText().equals("FG-SER-001")) {
                assertThat(row.get("orderCount").asLong()).isEqualTo(4);
                assertThat(row.get("firstOrderDate").asText()).isEqualTo(today.minusDays(5).toString());
                assertThat(row.get("lastOrderDate").asText()).isEqualTo(today.toString());
            } else {
                assertThat(row.get("fgCode").asText()).isEqualTo("FG-CRM-002");
                assertThat(row.get("orderCount").asLong()).isZero();
                assertThat(row.get("firstOrderDate").isNull()).isTrue();
                assertThat(row.get("lastOrderDate").isNull()).isTrue();
            }
        }
        JsonNode complete = item7(qso, check);
        assertThat(complete.get("level").asText()).isEqualTo("OK");
        assertThat(complete.get("details").toString()).contains("FG-CRM-002", "FG-SER-001", "管理档案完整");
        ok(call(qso, BASE + "/" + contract + "/terminate", Map.of("note", "合作结束")));
        JsonNode history = read(qa, roster);
        assertThat(history.size()).isEqualTo(2);
        assertThat(history.get(0).get("contracts").get(0).get("state").asText()).isEqualTo("已终止");
        mvc.perform(get("/api/reports/oem-roster").header("Authorization", "Bearer " + qa)).andExpect(status().isOk());
    }
}
