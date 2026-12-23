package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.demo.DemoDataLoader;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 测试目录和已生效的超限配方只留在独立库里。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-same-substance;MODE=MySQL;DB_CLOSE_DELAY=-1")
class SameSubstanceLimitIntegrationTest {

    @Autowired PlmSteps plm;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    private String admin;

    @BeforeEach
    void loginAdmin() throws Exception {
        admin = login("admin", "Admin@123456");
    }

    private JsonNode body(ResultActions response) throws Exception {
        return json.readTree(response.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private String login(String user, String password) throws Exception {
        return "Bearer " + body(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("username", user, "password", password))))
                .andExpect(status().isOk())).get("token").asText();
    }

    private ResultActions send(MockHttpServletRequestBuilder request, Object data) throws Exception {
        return mvc.perform(request.header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(data)));
    }

    private String bom(String code) throws Exception {
        var fg = Map.of("code", code, "name", "成品" + code, "itemType", "FG", "unit", "瓶", "active", true,
                "shelfMonths", 36, "netG", 100, "filingNo", "备案" + code);
        return "/api/boms/" + body(send(post("/api/items"), fg).andExpect(status().isOk())).get("id").asLong();
    }

    private Map<String, Object> material(String code, String inci, String cas, String limit) {
        Map<String, Object> data = new HashMap<>(Map.of("code", code, "name", "原料" + code, "itemType", "RM",
                "unit", "g", "active", true, "shelfMonths", 36, "inci", inci));
        if (cas != null) data.put("casNo", cas);
        if (limit != null) data.put("limitPct", new BigDecimal(limit));
        return data;
    }

    private long rm(String code, String inci, String cas, String limit) throws Exception {
        return body(send(post("/api/items"), material(code, inci, cas, limit)).andExpect(status().isOk())).get("id").asLong();
    }

    private Map<String, Object> formula(long a, long b, String qty) {
        return Map.of("lines", List.of(Map.of("itemId", a, "qtyPer", new BigDecimal(qty), "supplyMode", "BRAND"),
                Map.of("itemId", b, "qtyPer", new BigDecimal(qty), "supplyMode", "BRAND")));
    }

    private void restrict(String inci, String aliases, String cas, String max) throws Exception {
        var row = Map.of("catalog", "RESTRICTED", "inciName", inci, "aliases", aliases, "casNo", cas,
                "maxPct", new BigDecimal(max), "source", "测试目录");
        mvc.perform(post("/api/regulatory/import").header("Authorization", login("qa1", DemoDataLoader.DEMO_PASSWORD))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("rows", List.of(row), "dryRun", false))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.applied").value(true));
    }

    private void assertViolation(String fg, String codes) throws Exception {
        JsonNode result = body(mvc.perform(get("/api/regulatory/comparison").header("Authorization", admin)).andExpect(status().isOk()));
        int count = 0;
        for (JsonNode v : result.get("violations")) {
            if (fg.equals(v.get("fgCode").asText())) {
                count++;
                assertThat(v.get("itemCode").asText()).isEqualTo(codes);
                assertThat(v.get("message").asText()).contains("浓度合计 0.8% 超出限量 0.5%");
            }
        }
        assertThat(count).isEqualTo(1);
    }

    @Test
    void sameInciWithoutCatalogBlocksSaveAndMarksBothLines() throws Exception {
        String url = bom("SS-F1");
        long a = rm("SS-A1", "Fake Same", null, "1");
        long b = rm("SS-B1", "FAKE SAME", null, null);
        var data = formula(a, b, "0.9");
        String message = "原料SS-A1、原料SS-B1 是同一种物质，浓度合计 1.8% 超出限量 1%";
        assertThat(body(send(put(url), data).andExpect(status().isBadRequest())).get("message").asText()).contains(message);
        JsonNode preview = body(send(post(url + "/check"), data).andExpect(status().isOk()));
        assertThat(preview.size()).isEqualTo(2);
        for (JsonNode line : preview) {
            assertThat(line.get("checkLevel").asText()).isEqualTo("OVER_LIMIT");
            assertThat(line.get("checkMessage").asText()).isEqualTo(message);
            assertThat(line.get("concentrationPct").decimalValue()).isEqualByComparingTo("0.9");
        }
        send(put(url), formula(a, b, "0.4")).andExpect(status().isOk());
    }

    @Test
    void catalogNameAndAliasShareLimit() throws Exception {
        restrict("Fake Name", "Fake Alias", "", "1");
        long a = rm("SS-A2", "Fake Name", null, null);
        long b = rm("SS-B2", "Fake Alias", null, null);
        var response = send(put(bom("SS-F2")), formula(a, b, "0.9")).andExpect(status().isBadRequest());
        assertThat(body(response).get("message").asText()).contains("原料SS-A2、原料SS-B2", "浓度合计 1.8%");
    }

    @Test
    void differentNamesAndCasNumbersMatchOneEntry() throws Exception {
        restrict("Fake Cas", "", "1234-56-6；2345-67-7", "1");
        long a = rm("SS-A3", "Fake Left", "1234-56-6", null);
        long b = rm("SS-B3", "Fake Right", "2345-67-7", null);
        var response = send(put(bom("SS-F3")), formula(a, b, "0.9")).andExpect(status().isBadRequest());
        assertThat(body(response).get("message").asText()).contains("原料SS-A3、原料SS-B3", "浓度合计 1.8%");
    }

    @Test
    void tighterCatalogLimitFlagsEffectiveFormulaOnce() throws Exception {
        restrict("Fake Later", "", "", "1");
        long a = rm("SS-A4", "fake later", null, null);
        long b = rm("SS-B4", "FAKE LATER", null, null);
        send(put(bom("SS-F4")), formula(a, b, "0.4")).andExpect(status().isOk());
        plm.approveFirst();
        restrict("Fake Later", "", "", "0.5");
        assertViolation("SS-F4", "SS-A4、SS-B4");
    }

    @Test
    void materialLimitAloneCanFlagEffectiveFormulaByCas() throws Exception {
        long a = rm("SS-A5", "Fake A", "7732-18-5", "1");
        long b = rm("SS-B5", "Fake B", "7732-18-5", null);
        send(put(bom("SS-F5")), formula(a, b, "0.4")).andExpect(status().isOk());
        plm.approveFirst();
        send(put("/api/items/" + a), material("SS-A5", "Fake A", "7732-18-5", "0.5")).andExpect(status().isOk());
        assertViolation("SS-F5", "SS-A5、SS-B5");
    }

    @Test
    void individualFailureKeepsItsMessageAndSaveReportsBothProblems() throws Exception {
        String url = bom("SS-F7");
        long a = rm("SS-A7", "Fake Both", null, "0.5");
        long b = rm("SS-B7", "Fake Both", null, "1");
        var data = formula(a, b, "0.9");
        String own = "原料SS-A7 浓度 0.9% 超出限量 0.5%";
        String total = "原料SS-A7、原料SS-B7 是同一种物质，浓度合计 1.8% 超出限量 0.5%";
        assertThat(body(send(put(url), data).andExpect(status().isBadRequest())).get("message").asText()).contains(own, total);
        send(post(url + "/check"), data).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].checkMessage").value(own))
                .andExpect(jsonPath("$[1].checkMessage").value(total));
    }

    @Test
    void duplicateMaterialKeepsOriginalError() throws Exception {
        long a = rm("SS-A6", "Fake Duplicate", null, "1");
        send(put(bom("SS-F6")), formula(a, a, "0.9")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("同一物料在 BOM 中只能出现一次"));
    }
}
