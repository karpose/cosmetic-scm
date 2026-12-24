package com.cosmetic.scm.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.cosmetic.scm.PlmSteps;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.security.Capability;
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
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * 配方和用量不给销售和只读账号（{@link Capability#VIEW_FORMULA}）。做法同 {@link SalesPriceLeakScanTest}：
 * 用不会重复的单耗建一个成品，下单、发料，再用这两种岗位把所有 GET 接口和报表扫一遍，新接口自动被扫到。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-formula-leak;MODE=MySQL;DB_CLOSE_DELAY=-1")
class FormulaLeakScanTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired PlmSteps plm;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;
    @Autowired PartnerRepository partners;
    @Autowired BatchRepository batches;
    @Autowired ReportService reports;
    @Autowired RequestMappingHandlerMapping mappings;

    private String login(String u, String p) throws Exception {
        return ok(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", u, "password", p))))).get("token").asText();
    }

    private ResultActions call(String token, String url, Object body) throws Exception {
        return mvc.perform(post(url).header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private JsonNode ok(ResultActions r) throws Exception {
        return json.readTree(r.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void formulasAndUsageDoNotLeakToSalesAndViewer() throws Exception {
        String admin = login("admin", "Admin@123456");
        String qa = login("qa1", PWD);
        String qso = login("qso1", PWD);
        long rm = ok(call(admin, "/api/items", Map.of("code", "LK-RM", "name", "泄露扫描原料", "itemType", "RM", "unit", "kg", "banned", false, "active", true,
                "shelfMonths", 36, "inci", "Leak Scan Substance"))).get("id").asLong();
        long fg = ok(call(admin, "/api/items", Map.of("code", "LK-FG", "name", "泄露扫描成品", "itemType", "FG", "unit", "瓶", "banned", false, "active", true,
                "shelfMonths", 36, "netG", 1000, "filingNo", "备案LK"))).get("id").asLong();
        // 每件 0.013793 kg，净含量 1000 g：浓度 1.3793%；下单 1000 件要 13.793 kg
        List<Map<String, Object>> lines = List.of(Map.of("itemId", rm, "qtyPer", new BigDecimal("0.013793"), "supplyMode", "BRAND"));
        ok(mvc.perform(put("/api/boms/" + fg).header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("lines", lines)))));
        plm.approveFirst();
        LocalDate today = time.today();
        assertThat(ok(call(qso, "/api/opening-stock", Map.of("dryRun", false, "password", PWD, "rows", List.of(Map.of("itemCode", "LK-RM", "batchNo", "LK-LOT",
                "status", "RELEASED", "warehouseCode", "WH-MAIN", "qty", 20, "mfgDate", today.minusDays(5).toString(), "expDate", today.plusYears(2).toString(),
                "reportNo", "COA-LK"))))).get("applied").asBoolean()).isTrue();
        long factory = partners.findByCode("OEM-A3").orElseThrow().getId();
        long issued = ok(call(admin, "/api/mfg-orders", Map.of("factoryId", factory, "fgItemId", fg, "plannedQty", 1000, "plannedDate", today.plusDays(5).toString()))).get("id").asLong();
        ok(call(admin, "/api/mfg-orders/" + issued + "/issue", Map.of()));
        long planned = ok(call(admin, "/api/mfg-orders", Map.of("factoryId", factory, "fgItemId", fg, "plannedQty", 1000, "plannedDate", today.plusDays(9).toString()))).get("id").asLong();
        // 一个还没提交的变更，目录收紧后已生效的配方超限
        ok(call(admin, "/api/plm/formulas/" + fg + "/draft", Map.of("changeNote", "由 0.013793 提高（1.3793%）", "lines",
                List.of(Map.of("itemId", rm, "qtyPer", new BigDecimal("0.02"), "supplyMode", "BRAND")))));
        ok(call(qa, "/api/regulatory/import", Map.of("rows", List.of(new HashMap<>(Map.of("catalog", "RESTRICTED", "inciName", "Leak Scan Substance",
                "maxPct", new BigDecimal("1"), "source", "测试数据"))), "dryRun", false)));
        // 还没施行的一版更严，提前核对的结果里也有浓度
        ok(call(qa, "/api/regulatory/import", Map.of("rows", List.of(new HashMap<>(Map.of("catalog", "RESTRICTED", "inciName", "Leak Scan Substance",
                "maxPct", new BigDecimal("0.5"), "source", "测试数据", "effectiveFrom", today.plusDays(30).toString()))), "dryRun", false)));
        assertThat(ok(mvc.perform(get("/api/regulatory/comparison").header("Authorization", "Bearer " + qa))).get("upcoming").toString()).contains("1.3793");
        long doc = ok(call(qa, "/api/compliance/docs", Map.of("fgItemId", fg, "docType", "SAFETY", "title", "安全评估", "evaluator", "机构", "docDate", today.toString()))).get("id").asLong();
        plm.attach(OwnerType.COMPLIANCE_DOC, doc);

        Map<String, List<String>> values = new LinkedHashMap<>();
        values.put("id", List.of(String.valueOf(fg), String.valueOf(issued), String.valueOf(planned), String.valueOf(doc)));
        values.put("fgItemId", List.of(String.valueOf(fg)));
        values.put("itemId", List.of(String.valueOf(rm), String.valueOf(fg)));
        values.put("moId", List.of(String.valueOf(issued), String.valueOf(planned)));
        values.put("batchNo", List.of("LK-LOT"));
        Set<String> urls = ApiScan.getUrls(mappings, values);
        urls.add("/api/mfg-orders/readiness?factoryId=" + factory + "&fgItemId=" + fg);
        for (String key : reports.registeredReportKeys()) {
            urls.add("/api/reports/" + key + "?from=" + today.minusDays(1) + "&to=" + today.plusDays(1));
        }
        List<String> markers = List.of("0.013793", "1.3793", "13.793");

        // 能看配方的岗位看得到，扫描才有意义
        for (String url : List.of("/api/boms", "/api/plm/formulas", "/api/mfg-orders/" + issued, "/api/trace/LK-LOT", "/api/planning/kitting",
                "/api/compliance/products/" + fg + "/ingredients", "/api/regulatory/comparison", "/api/dashboard", "/api/reports/where-used")) {
            assertThat(hits(qa, url, markers)).as(url).isNotEmpty();
        }

        Map<String, Role> accounts = Map.of("sales1", Role.SALES, "viewer1", Role.VIEWER);
        List<String> denied = new ArrayList<>();
        for (Role r : Role.values()) {
            if (!r.isPortal() && !Capability.VIEW_FORMULA.roles().contains("ROLE_" + r.name())) {
                denied.add(r.name());
            }
        }
        assertThat(accounts.values()).extracting(Role::name).containsExactlyInAnyOrderElementsOf(denied);
        List<String> leaks = new ArrayList<>();
        for (String u : accounts.keySet()) {
            String token = login(u, PWD);
            for (String url : urls) {
                hits(token, url, markers).forEach(m -> leaks.add(u + " " + url + " 含 " + m));
            }
            // 页面要用的接口照常能开，只是没有配方内容
            for (String url : List.of("/api/boms", "/api/plm/formulas", "/api/mfg-orders/" + issued, "/api/trace/LK-LOT")) {
                mvc.perform(get(url).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
            }
            for (String url : List.of("/api/plm/pif/" + fg, "/api/plm/where-used/" + rm, "/api/compliance/products/" + fg + "/ingredients",
                    "/api/reports/where-used", "/api/attachments?ownerType=COMPLIANCE_DOC&ownerId=" + doc)) {
                mvc.perform(get(url).header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
            }
            call(token, "/api/boms/" + fg + "/check", Map.of("lines", lines)).andExpect(status().isForbidden());
            call(token, "/api/planning/materials", Map.of("lines", List.of(Map.of("fgItemId", fg, "qty", 1000)))).andExpect(status().isForbidden());
        }
        assertThat(leaks).isEmpty();
    }

    private List<String> hits(String token, String url, List<String> markers) throws Exception {
        var r = mvc.perform(get(url).header("Authorization", "Bearer " + token)).andReturn().getResponse();
        if (r.getStatus() != 200) {
            return List.of();
        }
        String text = ApiScan.readable(r.getContentAsByteArray());
        return markers.stream().filter(text::contains).toList();
    }
}
