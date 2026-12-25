package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.SupplyMode;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterDtos;
import com.cosmetic.scm.master.MasterImportService;
import com.cosmetic.scm.master.MasterService;
import com.cosmetic.scm.sales.SalesOrder;
import com.cosmetic.scm.sales.SalesOrderRepository;
import com.cosmetic.scm.sales.SoLine;
import com.cosmetic.scm.sales.SoLineRepository;
import com.cosmetic.scm.support.BusinessTime;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 采购周期、起订量和订货倍数：登记、导入、实际周期，以及补货建议、下单和齐套预检怎么用它。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-supply-terms;MODE=MySQL;DB_CLOSE_DELAY=-1")
class SupplyTermTest {

    private static int seq;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MasterService master;
    @Autowired MasterImportService imports;
    @Autowired SupplierSteps suppliers;
    @Autowired PlmSteps plm;
    @Autowired SalesOrderRepository salesOrders;
    @Autowired SoLineRepository soLines;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.cosmetic.scm.sourcing.SupplyTermService service;

    private final LocalDate today = BusinessTime.today();
    private final Map<String, String> tokens = new HashMap<>();

    private record Reply(int status, JsonNode body, String text) {
    }

    /** 一个成品：每瓶用品牌供料的瓶子 1 个、工厂代采的原料 0.05 kg，另有一家供应商。 */
    private record Case(String k, long factory, long supplier, long bottle, long raw, long fg) {
    }

    private <T> T as(String user, Supplier<T> action) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private Reply send(String user, MockHttpServletRequestBuilder request, Object body) throws Exception {
        if (!tokens.containsKey(user)) {
            tokens.put(user, json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("username", user, "password", user.equals("admin") ? "Admin@123456" : DemoDataLoader.DEMO_PASSWORD))))
                    .andReturn().getResponse().getContentAsString()).get("token").asText());
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        MockHttpServletResponse r = mvc.perform(request.header("Authorization", "Bearer " + tokens.get(user))).andReturn().getResponse();
        String text = r.getContentAsString(StandardCharsets.UTF_8);
        return new Reply(r.getStatus(), text.isBlank() ? null : json.readTree(text), text);
    }

    private JsonNode ok(Reply r) {
        assertThat(r.status()).as(r.text()).isEqualTo(200);
        return r.body();
    }

    private void refused(Reply r, String message) {
        assertThat(r.status()).as(r.text()).isEqualTo(400);
        assertThat(r.body().get("message").asText()).contains(message);
    }

    private Case newCase() {
        String k = "T" + (++seq);
        return as("admin", () -> {
            Long f = master.createPartner(new MasterDtos.PartnerReq("OEM-" + k, "受托厂" + k, PartnerKind.OEM, "LIC-" + k, today.plusYears(2), "护肤类", k, null, 0, null, null, true, false)).id();
            Long s = master.createPartner(new MasterDtos.PartnerReq("SUP-" + k, "供应商" + k, PartnerKind.SUPPLIER, null, null, null, null, null, 0, null, null, true, false)).id();
            suppliers.qualify(f);
            suppliers.qualify(s);
            Item bottle = master.createItem(new MasterDtos.ItemReq("PK-" + k, "瓶子" + k, ItemType.PK, "个", null, null, false, null, null, null, true, new BigDecimal("2"), null));
            Item raw = master.createItem(new MasterDtos.ItemReq("RM-" + k, "原料" + k, ItemType.RM, "kg", null, null, false, 24, null, null, true, new BigDecimal("50"), null));
            Item fg = master.createItem(new MasterDtos.ItemReq("FG-" + k, "成品" + k, ItemType.FG, "瓶", null, null, false, 36, "备案-" + k, new BigDecimal("30"), true, new BigDecimal("20"), null));
            imports.importBoms(new MasterImportService.BomImportReq(List.of(
                    new MasterImportService.BomImportRow("FG-" + k, "PK-" + k, BigDecimal.ONE, SupplyMode.BRAND),
                    new MasterImportService.BomImportRow("FG-" + k, "RM-" + k, new BigDecimal("0.02"), SupplyMode.OEM)), false));
            plm.approveFirst();
            return new Case(k, f, s, bottle.getId(), raw.getId(), fg.getId());
        });
    }

    private Reply term(String user, long partner, long item, Integer lead, String min, String multiple) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("leadDays", lead);
        body.put("minOrderQty", min);
        body.put("orderMultiple", multiple);
        return send(user, put("/api/supply-terms/" + partner + "/" + item), body);
    }

    private JsonNode order(Case c, Object qty, LocalDate expected) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("supplierId", c.supplier, "lines", List.of(Map.of("itemId", c.bottle, "qty", qty))));
        body.put("expectedDate", expected);
        return ok(send("purchase1", post("/api/purchase-orders"), body));
    }

    /** 近 90 天出库 900 件，日均正好 10 件。 */
    private void sold900(Case c) {
        SalesOrder so = new SalesOrder();
        so.setSoNo("SO-" + c.k);
        so.setCustomerId(jdbc.queryForObject("select min(id) from partner where kind = 'CUSTOMER'", Long.class));
        so.setWarehouseId(jdbc.queryForObject("select id from warehouse where code = 'WH-MAIN'", Long.class));
        so.setOrderDate(today.minusDays(5));
        so.setStatus("SHIPPED");
        so.setCreatedAt(BusinessTime.now());
        salesOrders.save(so);
        SoLine l = new SoLine();
        l.setSoId(so.getId());
        l.setItemId(c.fg);
        l.setQty(new BigDecimal("900"));
        soLines.save(l);
    }

    private JsonNode plan(Case c) throws Exception {
        for (JsonNode r : ok(send("prod1", get("/api/planning/finished-goods?fresh=true"), null))) {
            if (r.get("itemId").asLong() == c.fg) {
                return r;
            }
        }
        throw new AssertionError("没有这个成品");
    }

    private JsonNode row(long partner, long item) throws Exception {
        for (JsonNode r : ok(send("viewer1", get("/api/supply-terms"), null))) {
            if (r.get("partnerId").asLong() == partner && r.get("itemId").asLong() == item) {
                return r;
            }
        }
        return null;
    }

    private String audit(String action, String target) {
        return String.join("\n", jdbc.queryForList("select detail from audit_log where action = ? and target = ? order by id", String.class, action, target));
    }

    @Test
    void onlyPurchasingRegistersSuppliersAndTheRightKindOfItem() throws Exception {
        Case c = newCase();
        assertThat(term("qa1", c.supplier, c.bottle, 10, null, null).status()).isEqualTo(403);
        refused(term("prod1", c.supplier, c.bottle, 10, null, null), "由采购登记");
        refused(term("purchase1", c.supplier, c.fg, 10, null, null), "供应商只登记原料和包材");
        refused(term("purchase1", c.factory, c.bottle, 10, null, null), "只登记成品和半成品");
        refused(term("purchase1", c.supplier, c.bottle, null, null, null), "至少填一项");
        refused(term("purchase1", c.supplier, c.bottle, 731, null, null), "最多 730 天");
        refused(term("purchase1", c.supplier, c.bottle, 1, "0", null), "起订量要大于 0");
        refused(term("purchase1", c.supplier, c.bottle, 1, "0.00001", null), "4 位小数");

        ok(term("prod1", c.factory, c.fg, 20, "3000", null));
        ok(term("purchase1", c.supplier, c.bottle, 25, "5000", "500"));
        ok(term("purchase1", c.supplier, c.bottle, 30, "5000", null));
        // 改了什么都留得下来；没有变化的不写
        ok(term("purchase1", c.supplier, c.bottle, 30, "5000.0", null));
        String[] log = audit("登记采购周期和起订量", "SUP-" + c.k + "/PK-" + c.k).split("\n");
        assertThat(log).hasSize(2);
        assertThat(log[1]).contains("周期（天） 25 → 30", "订货倍数 500 → 空").doesNotContain("起订量");
        JsonNode r = row(c.supplier, c.bottle);
        assertThat(r.get("leadDays").asInt()).isEqualTo(30);
        assertThat(r.get("orderMultiple").isNull()).isTrue();

        ok(send("purchase1", delete("/api/supply-terms/" + c.supplier + "/" + c.bottle), null));
        assertThat(row(c.supplier, c.bottle)).isNull();
        assertThat(send("purchase1", delete("/api/supply-terms/" + c.supplier + "/" + c.bottle), null).status()).isEqualTo(404);
    }

    @Test
    void finishedGoodsPlanUsesFactoryLeadMaterialLeadAndMinimumOrder() throws Exception {
        Case c = newCase();
        sold900(c);
        // 没登记：日均 10，再订货点 = 10 × 30 + 10 × 15 = 450，补到 450 + 600 = 1050，按 100 取整
        JsonNode before = plan(c);
        assertThat(before.get("leadDays").asInt()).isEqualTo(30);
        assertThat(before.get("factoryLeadDays").isNull()).isTrue();
        assertThat(before.get("suggested").decimalValue()).isEqualByComparingTo("1100");

        ok(term("purchase1", c.factory, c.fg, 20, "3000", "1000"));
        ok(term("purchase1", c.supplier, c.bottle, 40, null, null));
        // 没买过、没进名录，不知道向谁买，备料周期先不算；没做过的成品用唯一登记的那家
        JsonNode one = plan(c);
        assertThat(one.get("factoryId").asLong()).isEqualTo(c.factory);
        assertThat(one.get("leadDays").asInt()).isEqualTo(20);
        assertThat(one.get("need").decimalValue()).isEqualByComparingTo("950");       // 10 × (20 + 15 + 60)
        assertThat(one.get("suggested").decimalValue()).isEqualByComparingTo("3000"); // 补到起订量
        assertThat(one.get("coverAfterDays").asInt()).isEqualTo(300);

        // 买过 100 个，补一次要 3000 个，不够：交付周期 = 20 + 40
        order(c, 100, null);
        JsonNode two = plan(c);
        assertThat(two.get("materialLeadDays").asInt()).isEqualTo(40);
        assertThat(two.get("leadDays").asInt()).isEqualTo(60);
        assertThat(two.get("reorderPoint").decimalValue()).isEqualByComparingTo("750");

        // 在途够补一次的，不再加备料周期
        order(c, 2900, null);
        JsonNode three = plan(c);
        assertThat(three.get("materialLeadDays").isNull()).isTrue();
        assertThat(three.get("leadDays").asInt()).isEqualTo(20);
    }

    @Test
    void materialRowsRoundToMinimumAndTellTheLeadTime() throws Exception {
        Case c = newCase();
        order(c, 100, null);
        ok(term("purchase1", c.supplier, c.bottle, 40, "1000", "300"));
        JsonNode rows = ok(send("prod1", post("/api/planning/materials"), Map.of("lines", List.of(Map.of("fgItemId", c.fg, "qty", 500, "factoryId", c.factory)))));
        assertThat(rows).hasSize(1);
        JsonNode r = rows.get(0);
        assertThat(r.get("need").decimalValue()).isEqualByComparingTo("400");
        assertThat(r.get("suggested").decimalValue()).isEqualByComparingTo("1200");
        assertThat(r.get("leadDays").asInt()).isEqualTo(40);

        // 在途够用的不订，起订量再大也是 0
        JsonNode enough = ok(send("prod1", post("/api/planning/materials"), Map.of("lines", List.of(Map.of("fgItemId", c.fg, "qty", 100, "factoryId", c.factory)))));
        assertThat(enough.get(0).get("suggested").decimalValue()).isZero();
    }

    @Test
    void purchaseOrderFillsExpectedDateAndOnlyReminds() throws Exception {
        Case c = newCase();
        assertThat(order(c, 10, null).get("expectedDate").isNull()).isTrue();
        ok(term("purchase1", c.supplier, c.bottle, 40, "1000", "300"));

        JsonNode po = order(c, 500, null);
        assertThat(po.get("expectedDate").asText()).isEqualTo(today.plusDays(40).toString());
        assertThat(audit("新建采购单", po.get("poNo").asText())).contains("低于起订量 1000 个", "不是 300 个的整数倍").doesNotContain("早于");

        JsonNode early = order(c, 1200, today.plusDays(10));
        assertThat(early.get("expectedDate").asText()).isEqualTo(today.plusDays(10).toString());
        assertThat(audit("新建采购单", early.get("poNo").asText())).contains("早于按周期 40 天算的 " + today.plusDays(40)).doesNotContain("起订量");
    }

    @Test
    void factoryOrderFillsPlannedDateAndKittingTellsWhenItCannotMakeIt() throws Exception {
        Case c = newCase();
        order(c, 1, null);
        ok(term("prod1", c.factory, c.fg, 20, "3000", null));
        ok(term("purchase1", c.supplier, c.bottle, 40, null, null));
        JsonNode mo = ok(send("prod1", post("/api/mfg-orders"), Map.of("factoryId", c.factory, "fgItemId", c.fg, "plannedQty", 1000)));
        assertThat(mo.get("plannedDate").asText()).isEqualTo(today.plusDays(20).toString());
        assertThat(audit("新建委托单", mo.get("moNo").asText())).contains("低于起订量 3000 瓶");

        assertThat(shortageHint(mo)).contains("采购周期 40 天", "最快 " + today.plusDays(40) + " 到货", "赶不上计划日期 " + today.plusDays(20), "还要生产 20 天");
        // 40 天到货，再生产 20 天：第 60 天正好赶上
        JsonNode later = ok(send("prod1", post("/api/mfg-orders"), Map.of("factoryId", c.factory, "fgItemId", c.fg, "plannedQty", 3000, "plannedDate", today.plusDays(60).toString())));
        assertThat(shortageHint(later)).contains("采购周期 40 天").doesNotContain("赶不上");
    }

    private String shortageHint(JsonNode mo) throws Exception {
        for (JsonNode o : ok(send("prod1", get("/api/planning/kitting"), null))) {
            if (o.get("moNo").asText().equals(mo.get("moNo").asText())) {
                return o.get("shortages").get(0).get("supplyHint").asText();
            }
        }
        throw new AssertionError("齐套预检里没有这张单");
    }

    @Test
    void listShowsActualLeadAndSourcesNotRegisteredYet() throws Exception {
        Case c = newCase();
        long wh = jdbc.queryForObject("select id from warehouse where code = 'WH-MAIN'", Long.class);
        for (int days : new int[] {10, 13}) {
            JsonNode po = order(c, 100, null);
            ok(send("purchase1", post("/api/purchase-orders/" + po.get("id").asLong() + "/receipts"), Map.of("lines", List.of(Map.of(
                    "poLineId", po.get("lines").get(0).get("id").asLong(), "qty", 100, "extBatchNo", "E-" + days, "warehouseId", wh)))));
            jdbc.update("update purchase_order set order_date = ? where id = ?", today.minusDays(days), po.get("id").asLong());
        }
        JsonNode r = row(c.supplier, c.bottle);
        assertThat(r.get("registered").asBoolean()).isFalse();
        assertThat(r.get("actualCount").asInt()).isEqualTo(2);
        assertThat(r.get("actualAvg").asInt()).isEqualTo(12);   // 11.5 向上取整
        assertThat(r.get("actualMax").asInt()).isEqualTo(13);

        ok(term("purchase1", c.supplier, c.bottle, 7, null, null));
        assertThat(row(c.supplier, c.bottle).get("slower").asBoolean()).isTrue();
        ok(term("purchase1", c.supplier, c.bottle, 12, null, null));
        assertThat(row(c.supplier, c.bottle).get("slower").asBoolean()).isFalse();
        MockHttpServletResponse file = mvc.perform(get("/api/reports/supply-terms").header("Authorization", "Bearer " + tokens.get("viewer1"))).andReturn().getResponse();
        assertThat(file.getStatus()).isEqualTo(200);
        assertThat(file.getContentAsByteArray()).isNotEmpty();
    }

    @Test
    void importKeepsBlankCellsAndWritesAllOrNothing() throws Exception {
        Case c = newCase();
        ok(term("purchase1", c.supplier, c.bottle, 25, "5000", "500"));
        Map<String, Object> change = Map.of("partnerCode", "sup-" + c.k.toLowerCase(), "itemCode", "PK-" + c.k, "leadDays", 30);
        Map<String, Object> add = Map.of("partnerCode", "OEM-" + c.k, "itemCode", "FG-" + c.k, "minOrderQty", 3000);

        JsonNode bad = ok(send("purchase1", post("/api/supply-terms/import"), Map.of("dryRun", false, "rows", List.of(change, add,
                Map.of("partnerCode", "NOPE", "itemCode", "PK-" + c.k, "leadDays", 1), Map.of("partnerCode", "SUP-" + c.k, "itemCode", "PK-" + c.k, "leadDays", 1),
                Map.of("partnerCode", "SUP-" + c.k, "itemCode", "RM-" + c.k)))));
        assertThat(bad.get("applied").asBoolean()).isFalse();
        assertThat(bad.get("errors").toString()).contains("NOPE 不存在", "和前面的行重复", "至少填一项");
        assertThat(row(c.supplier, c.bottle).get("leadDays").asInt()).isEqualTo(25);

        JsonNode dry = ok(send("purchase1", post("/api/supply-terms/import"), Map.of("dryRun", true, "rows", List.of(change, add))));
        assertThat(dry.get("errors")).isEmpty();
        assertThat(row(c.supplier, c.bottle).get("leadDays").asInt()).isEqualTo(25);

        JsonNode done = ok(send("purchase1", post("/api/supply-terms/import"), Map.of("dryRun", false, "rows", List.of(change, add))));
        assertThat(done.get("created").asInt()).isEqualTo(1);
        assertThat(done.get("updated").asInt()).isEqualTo(1);
        JsonNode r = row(c.supplier, c.bottle);
        assertThat(r.get("leadDays").asInt()).isEqualTo(30);
        assertThat(r.get("minOrderQty").decimalValue()).isEqualByComparingTo("5000");
        assertThat(row(c.factory, c.fg).get("minOrderQty").decimalValue()).isEqualByComparingTo("3000");
        assertThat(audit("导入采购周期和起订量", "2 条")).contains("周期（天） 25 → 30", "起订量 空 → 3000");

        // 生产部导入供应商的行也不行
        assertThat(ok(send("prod1", post("/api/supply-terms/import"), Map.of("dryRun", true, "rows", List.of(change)))).get("errors").toString()).contains("由采购登记");
    }

    @Test
    void quotedLeadIsKeptWithoutTouchingTheMinimum() throws Exception {
        Case c = newCase();
        ok(term("purchase1", c.supplier, c.bottle, 25, "5000", null));
        as("admin", () -> {
            service.recordLead(c.supplier, c.bottle, 18, "询价定标 RFQ-1");
            return null;
        });
        JsonNode r = row(c.supplier, c.bottle);
        assertThat(r.get("leadDays").asInt()).isEqualTo(18);
        assertThat(r.get("minOrderQty").decimalValue()).isEqualByComparingTo("5000");
    }
}
