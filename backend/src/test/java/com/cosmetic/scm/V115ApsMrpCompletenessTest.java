package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.SupplyMode;
import com.cosmetic.scm.inventory.OpeningStockService;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterDtos;
import com.cosmetic.scm.master.MasterImportService;
import com.cosmetic.scm.master.MasterService;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.mes.WorkAreaService;
import com.cosmetic.scm.planning.PlanningTodoProvider;
import com.cosmetic.scm.production.ProductionService;
import com.cosmetic.scm.purchase.PurchaseService;
import com.cosmetic.scm.security.UserRepository;
import com.cosmetic.scm.support.BusinessTime;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** V115 APS / MRP 计划模块完整性集成测试。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-v115;MODE=MySQL;DB_CLOSE_DELAY=-1")
class V115ApsMrpCompletenessTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MasterService master;
    @Autowired MasterImportService imports;
    @Autowired OpeningStockService opening;
    @Autowired ProductionService production;
    @Autowired PurchaseService purchase;
    @Autowired WorkAreaService workAreas;
    @Autowired SupplierSteps suppliers;
    @Autowired PlmSteps plm;
    @Autowired UserRepository users;
    @Autowired PartnerRepository partners;
    @Autowired PlanningTodoProvider planningTodos;

    private <T> T as(String user, Supplier<T> s) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        try {
            return s.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private String login(String u) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", u, "password", "admin".equals(u) ? "Admin@123456" : PWD))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("token").asText();
    }

    @Test
    void priceMaskingAndCustomFgExportWork() throws Exception {
        String prodToken = login("prod1");
        String adminToken = login("admin");

        // 生产计划兼仓库岗位无价格权限，finished-goods 返回的 unitCost / listPrice 必须脱敏为 null
        JsonNode whRows = json.readTree(mvc.perform(get("/api/planning/finished-goods?fresh=true")
                        .header("Authorization", "Bearer " + prodToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(whRows.size()).isGreaterThan(0);
        for (JsonNode r : whRows) {
            assertThat(r.get("unitCost").isNull()).isTrue();
            assertThat(r.get("listPrice").isNull()).isTrue();
        }

        // 管理员有价格权限，能看到成本与指导价（且不被前面生产计划用户的缓存污染）
        JsonNode adminRows = json.readTree(mvc.perform(get("/api/planning/finished-goods")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat((Iterable<JsonNode>) adminRows).anySatisfy(row -> {
            assertThat(row.path("code").asText()).isEqualTo("FG-SER-001");
            assertThat(row.path("listPrice").decimalValue()).isEqualByComparingTo("199");
        });

        // 自定义参数导出 Excel
        byte[] xlsx = mvc.perform(get("/api/planning/export/fg?useForecast=true&excludeNearExpiry=true")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(xlsx.length).isGreaterThan(100);
    }

    @Test
    void scrapSafetyStockForecastOverrideTimePhasedAndApsFlow() throws Exception {
        LocalDate today = BusinessTime.today();
        String adminToken = login("admin");
        String prodToken = login("prod1");

        var ctx = as("admin", () -> {
            Long oemId = master.createPartner(new MasterDtos.PartnerReq(
                    "OEM-V115", "V115 受托厂", PartnerKind.OEM, "LIC-V115", today.plusYears(2),
                    "护肤", "V15", null, 0, null, null, true, false)).id();
            suppliers.qualify(oemId);
            Item rm = master.createItem(new MasterDtos.ItemReq(
                    "RM-V115", "V115 玻色因", ItemType.RM, "kg", null, null, false, 24,
                    null, null, true, new BigDecimal("200"), null));
            Item fg = master.createItem(new MasterDtos.ItemReq(
                    "FG-V115", "V115 抗老霜", ItemType.FG, "瓶", null, null, false, 36,
                    "备案-V115", new BigDecimal("50"), true, new BigDecimal("60"), new BigDecimal("299")));
            imports.importBoms(new MasterImportService.BomImportReq(List.of(
                    new MasterImportService.BomImportRow("FG-V115", "RM-V115", new BigDecimal("0.1"), SupplyMode.BRAND)), false));
            plm.approveFirst();
            return new long[] {oemId, rm.getId(), fg.getId()};
        });

        // 1. 维护 BOM 损耗率 10%、原料安全库存 5kg & 检验周期 2 天、受托厂日产能 500 件
        mvc.perform(put("/api/planning/params/boms/" + ctx[2] + "/scrap")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("lines", List.of(Map.of("itemId", ctx[1], "scrapPct", 10))))))
                .andExpect(status().isOk());
        mvc.perform(put("/api/planning/params/items/" + ctx[1])
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("safetyStock", 5, "qcLeadDays", 2))))
                .andExpect(status().isOk());
        mvc.perform(put("/api/planning/params/partners/" + ctx[0] + "/capacity")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("dailyCapacity", 500))))
                .andExpect(status().isOk());

        // 2. 验证 MRP 展开含 10% 损耗（1000 × 0.1 × 1.1 = 110）+ 5 kg 安全库存 = 115 kg
        JsonNode matRows = json.readTree(mvc.perform(post("/api/planning/materials")
                        .header("Authorization", "Bearer " + prodToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("lines", List.of(Map.of("fgItemId", ctx[2], "qty", 1000, "factoryId", ctx[0]))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(matRows.get(0).get("gross").decimalValue()).isEqualByComparingTo("110");
        assertThat(matRows.get(0).get("scrapQty").decimalValue()).isEqualByComparingTo("10");
        assertThat(matRows.get(0).get("safetyStock").decimalValue()).isEqualByComparingTo("5");
        assertThat(matRows.get(0).get("need").decimalValue()).isEqualByComparingTo("115");

        // 3. S&OP 人工预测修正：新品无历史出库，录入当月 3000 瓶后开启 useForecast 应算出日均并触发补货建议
        String ym = YearMonth.from(today).toString();
        JsonNode ov = json.readTree(mvc.perform(post("/api/planning/forecast-overrides")
                        .header("Authorization", "Bearer " + prodToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("itemId", ctx[2], "planMonth", ym, "forecastQty", 3000, "reason", "新品首铺"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode fgFc = json.readTree(mvc.perform(get("/api/planning/finished-goods?useForecast=true&fresh=true")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode v115Fg = null;
        for (JsonNode n : fgFc) {
            if ("FG-V115".equals(n.get("code").asText())) v115Fg = n;
        }
        assertThat(v115Fg).isNotNull();
        assertThat(v115Fg.get("hasForecastOverride").asBoolean()).isTrue();
        assertThat(v115Fg.get("dailyDemand").decimalValue()).isPositive();
        assertThat(v115Fg.get("suggested").decimalValue()).isPositive();

        // 4. 保存计划快照并批量原子生成 2 张工单，校验快照达成率与 APS 自动顺排
        JsonNode snap = json.readTree(mvc.perform(post("/api/planning/snapshots")
                        .header("Authorization", "Bearer " + prodToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("title", "V115 月度计划",
                                "planLines", List.of(Map.of("itemId", ctx[2], "plannedQty", 1000, "factoryId", ctx[0]))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

        JsonNode initial = json.readTree(mvc.perform(get("/api/planning/snapshots/" + snap.get("id").asLong())
                        .header("Authorization", "Bearer " + prodToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(initial.get("totalOrdered").decimalValue()).isZero();

        JsonNode batchRes = json.readTree(mvc.perform(post("/api/planning/batch-mos")
                        .header("Authorization", "Bearer " + prodToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("lines", List.of(
                                Map.of("factoryId", ctx[0], "fgItemId", ctx[2], "plannedQty", 600, "plannedDate", today.plusDays(2), "priority", 10),
                                Map.of("factoryId", ctx[0], "fgItemId", ctx[2], "plannedQty", 400, "plannedDate", today.plusDays(2), "priority", 20))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(batchRes.get("count").asInt()).isEqualTo(2);

        JsonNode snapDetail = json.readTree(mvc.perform(get("/api/planning/snapshots/" + snap.get("id").asLong())
                        .header("Authorization", "Bearer " + prodToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(snapDetail.get("totalOrdered").decimalValue()).isEqualByComparingTo("1000");

        // 5. 分时段 MRP、APS 排程看板、自动重排、ATP 试算、报表导出与 TodoProvider 均可正常执行
        JsonNode tp = json.readTree(mvc.perform(post("/api/planning/time-phased-mrp")
                        .header("Authorization", "Bearer " + prodToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("weeks", 8))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tp.toString()).contains("RM-V115");
        // 没登记采购周期的：有检验周期的只算检验天数，两样都没有的留空，不能报错
        assertThat((Iterable<JsonNode>) tp).anySatisfy(row -> {
            assertThat(row.path("code").asText()).isEqualTo("RM-V115");
            assertThat(row.path("leadDays").asInt()).isEqualTo(2);
        });
        assertThat((Iterable<JsonNode>) tp).anySatisfy(row -> assertThat(row.path("leadDays").isNull()).isTrue());

        JsonNode board = json.readTree(mvc.perform(get("/api/planning/aps/board?days=14")
                        .header("Authorization", "Bearer " + prodToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(board.get("summary").get("overloadedDays").asInt()).isGreaterThan(0);

        JsonNode auto = json.readTree(mvc.perform(post("/api/planning/aps/auto-schedule")
                        .header("Authorization", "Bearer " + prodToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("apply", true))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(auto.get("applied").asBoolean()).isTrue();
        assertThat(auto.get("changedCount").asInt()).isGreaterThan(0);

        JsonNode atp = json.readTree(mvc.perform(get("/api/planning/aps/atp?itemId=" + ctx[2] + "&qty=500")
                        .header("Authorization", "Bearer " + prodToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(atp.get("basis").asText()).isEqualTo("ATP_WIP");

        byte[] mrpXlsx = mvc.perform(get("/api/reports/planning-mrp-timephased")
                        .header("Authorization", "Bearer " + prodToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(mrpXlsx.length).isGreaterThan(100);

        byte[] apsXlsx = mvc.perform(get("/api/reports/planning-aps-schedule")
                        .header("Authorization", "Bearer " + prodToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(apsXlsx.length).isGreaterThan(100);

        assertThat(planningTodos.todos()).isNotEmpty();

        // 清理预测修正
        mvc.perform(delete("/api/planning/forecast-overrides/" + ov.get("id").asLong())
                        .header("Authorization", "Bearer " + prodToken))
                .andExpect(status().isOk());
    }
}
