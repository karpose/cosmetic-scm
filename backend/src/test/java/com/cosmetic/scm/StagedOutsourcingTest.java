package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.SupplyMode;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.OpeningStockService;
import com.cosmetic.scm.inventory.Stock;
import com.cosmetic.scm.inventory.StockRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterDtos;
import com.cosmetic.scm.master.MasterImportService;
import com.cosmetic.scm.master.MasterService;
import com.cosmetic.scm.security.UserRepository;
import com.cosmetic.scm.security.UserService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 分段委托：一家配制料体，检验放行后发给另一家灌装和包装，各下各的单、各算各的加工费。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-staged;MODE=MySQL;DB_CLOSE_DELAY=-1")
class StagedOutsourcingTest {

    private static final String ADMIN_PWD = "Admin@123456";
    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired SupplierSteps suppliers;
    @Autowired PlmSteps plm;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MasterService master;
    @Autowired MasterImportService imports;
    @Autowired OpeningStockService opening;
    @Autowired BatchRepository batches;
    @Autowired StockRepository stocks;
    @Autowired UserRepository users;
    @Autowired UserService userService;

    private final LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
    private final Map<String, String> tokens = new HashMap<>();
    private long main;
    private int seq;

    private record Reply(int status, JsonNode body, String text) {
        String message() {
            return body.get("message").asText();
        }
    }

    @BeforeAll
    void warehouse() {
        main = master.listWarehouses().stream().filter(w -> "WH-MAIN".equals(w.code())).findFirst().orElseThrow().id();
    }

    private <T> T as(String user, Supplier<T> action) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private Reply send(String user, MockHttpServletRequestBuilder request) throws Exception {
        if (!tokens.containsKey(user)) {
            tokens.put(user, json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("username", user, "password", user.equals("admin") ? ADMIN_PWD : PWD)))).andReturn().getResponse().getContentAsString()).get("token").asText());
        }
        MockHttpServletResponse r = mvc.perform(request.header("Authorization", "Bearer " + tokens.get(user))).andReturn().getResponse();
        String text = r.getContentAsString(StandardCharsets.UTF_8);
        return new Reply(r.getStatus(), text.isBlank() ? null : json.readTree(text), text);
    }

    private Reply call(String user, String url, Object body) throws Exception {
        return send(user, post(url).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private JsonNode ok(Reply r) {
        assertThat(r.status()).as(r.text()).isEqualTo(200);
        return r.body();
    }

    private void refused(Reply r, String... parts) {
        assertThat(r.status()).as(r.text()).isEqualTo(400);
        assertThat(r.message()).contains(parts);
    }

    private JsonNode read(String user, String url) throws Exception {
        return ok(send(user, get(url)));
    }

    /** 配制厂、灌装厂各有寄存仓和门户账号；成品 30 g 一瓶，用品牌供料原料 0.02 kg、配制厂代采 0.01 kg、品牌供料的瓶 1 个；料体按 kg 管理，30 天内用完。 */
    private record Case(long maker, long filler, long fillerWh, long raw, long sourced, long bottle, long fg, long bulk, String key) {
    }

    private Case newCase() {
        String k = "S" + (++seq);
        long[] ids = as("admin", () -> {
            long[] f = new long[2];
            long[] w = new long[2];
            String[] role = {"mk", "fl"};
            for (int i = 0; i < 2; i++) {
                f[i] = master.createPartner(new MasterDtos.PartnerReq("OEM-" + role[i] + k, (i == 0 ? "配制厂" : "灌装厂") + k, PartnerKind.OEM, "LIC-" + role[i] + k, today.plusYears(2), "护肤类", k, null, 0, null, null, true, false)).id();
                suppliers.qualify(f[i]);
                w[i] = master.createWarehouse(new MasterDtos.WarehouseReq("WH-" + role[i] + k, "寄存仓" + role[i] + k, WarehouseKind.OEM, f[i])).id();
                userService.newUser(role[i] + "-" + k, role[i] + "-" + k, PWD, EnumSet.of(Role.OEM_PORTAL), f[i], false);
            }
            Item rm = master.createItem(new MasterDtos.ItemReq("RM-" + k, "供料" + k, ItemType.RM, "kg", "INCI-A" + k, null, false, 24, null, null, true, new BigDecimal("100"), null));
            Item ext = master.createItem(new MasterDtos.ItemReq("RX-" + k, "代采" + k, ItemType.RM, "kg", "INCI-B" + k, null, false, 24, null, null, true, new BigDecimal("50"), null));
            Item pk = master.createItem(new MasterDtos.ItemReq("PK-" + k, "瓶" + k, ItemType.PK, "个", null, null, false, 36, null, null, true, new BigDecimal("2"), null));
            Item fg = master.createItem(new MasterDtos.ItemReq("FG-" + k, "成品" + k, ItemType.FG, "瓶", null, null, false, 36, "备案-" + k, new BigDecimal("30"), true, null, null));
            imports.importBoms(new MasterImportService.BomImportReq(List.of(
                    new MasterImportService.BomImportRow("FG-" + k, "RM-" + k, new BigDecimal("0.02"), SupplyMode.BRAND),
                    new MasterImportService.BomImportRow("FG-" + k, "RX-" + k, new BigDecimal("0.01"), SupplyMode.OEM),
                    new MasterImportService.BomImportRow("FG-" + k, "PK-" + k, BigDecimal.ONE, SupplyMode.BRAND)), false));
            plm.approveFirst();
            return new long[] {f[0], f[1], w[1], rm.getId(), ext.getId(), pk.getId(), fg.getId()};
        });
        as("qso1", () -> {
            assertThat(opening.run(new OpeningStockService.OpeningReq(List.of(
                    new OpeningStockService.OpeningRow("RM-" + k, "LOT-" + k, null, today.minusDays(10), today.plusMonths(18), "WH-MAIN", new BigDecimal("500"), BatchStatus.RELEASED, null, "COA", null, null),
                    new OpeningStockService.OpeningRow("PK-" + k, "BTL-" + k, null, today.minusDays(10), today.plusMonths(18), "WH-MAIN", new BigDecimal("9000"), BatchStatus.RELEASED, null, "COA", null, null)), false, null),
                    users.findByUsername("qso1").orElseThrow()).errors()).isEmpty();
            return null;
        });
        return new Case(ids[0], ids[1], ids[2], ids[3], ids[4], ids[5], ids[6], 0, k);
    }

    private Reply newBulk(Case c, String code, String unit, Integer days, String basis) throws Exception {
        Map<String, Object> m = new HashMap<>(Map.of("code", code, "name", "料体" + code, "itemType", "SF", "unit", unit, "bulkOfItemId", c.fg, "active", true));
        m.put("shelfDays", days);
        m.put("shelfBasis", basis);
        return call("admin", "/api/items", m);
    }

    private Case withBulk() throws Exception {
        Case c = newCase();
        long bulk = ok(newBulk(c, "SF-" + c.key, "kg", 30, "中试料体放置 30 天的验证报告 YZ-01")).get("id").asLong();
        return new Case(c.maker, c.filler, c.fillerWh, c.raw, c.sourced, c.bottle, c.fg, bulk, c.key);
    }

    private Reply create(long factory, Case c, String stage, int qty) throws Exception {
        return call("prod1", "/api/mfg-orders", Map.of("factoryId", factory, "fgItemId", c.fg, "stage", stage, "plannedQty", qty, "plannedDate", today.plusDays(10).toString()));
    }

    private static String url(long mo) {
        return "/api/mfg-orders/" + mo;
    }

    private Reply issue(long mo) throws Exception {
        return call("prod1", url(mo) + "/issue", Map.of());
    }

    private Reply complete(long mo, Object qty, LocalDate mfg, List<Map<String, Object>> ext) throws Exception {
        return call("prod1", url(mo) + "/complete", Map.of("actualQty", qty, "mfgDate", mfg.toString(), "extBatchNo", "F-" + mo, "warehouseId", main, "oemReleased", true, "extMaterials", ext));
    }

    private Batch output(JsonNode mo) {
        return batches.findByBatchNo(mo.get("outBatchNo").asText()).orElseThrow();
    }

    /** 配制 qty kg，返回待检的料体批次。 */
    private Batch bulk(Case c, int qty) throws Exception {
        long mo = ok(create(c.maker, c, "BULK", qty)).get("id").asLong();
        ok(issue(mo));
        return output(ok(complete(mo, qty, today, List.of(Map.of("itemId", c.sourced, "extBatchNo", "X-" + c.key, "qty", new BigDecimal(qty).multiply(new BigDecimal("1000")).multiply(new BigDecimal("0.01")).divide(new BigDecimal("30"), 4, java.math.RoundingMode.UP))))));
    }

    private Reply decide(Batch b, String decision) throws Exception {
        return call("qa1", "/api/quality/batches/" + b.getId() + "/material-decision", Map.of("decision", decision, "reportNo", "Q-1", "note", "按半成品标准检验", "password", PWD));
    }

    private Reply release(Batch b, String decision) throws Exception {
        return call("qso1", "/api/quality/batches/" + b.getId() + "/market-release", Map.of("decision", decision, "reportNo", "FR-1", "note", "核对过",
                "oemReleaseReviewed", true, "inspectionPassed", true, "recordsComplete", true, "consistentWithFiling", true, "retainQty", 3, "retainLocation", "A1", "password", PWD));
    }

    private BigDecimal onHand(Batch b, long warehouse) {
        return stocks.findByBatchId(b.getId()).stream().filter(s -> s.getWarehouseId() == warehouse).map(Stock::getQty).findFirst().orElse(BigDecimal.ZERO);
    }

    private JsonNode row(JsonNode list, String field, String value) {
        for (JsonNode n : list) {
            if (value.equals(n.path(field).asText())) {
                return n;
            }
        }
        return null;
    }

    /** 半成品的资料：属于哪个成品、按重量管理、使用期限和依据都要有，一个产品只用一个。 */
    @Test
    void bulkItemNeedsItsProductUnitAndUsePeriod() throws Exception {
        Case c = newCase();
        refused(create(c.maker, c, "BULK", 30), "还没有登记半成品");
        refused(newBulk(c, "SF-" + c.key, "瓶", 30, "验证报告"), "单位只能是 kg 或 g");
        refused(newBulk(c, "SF-" + c.key, "kg", null, null), "使用期限");
        long id = ok(newBulk(c, "SF-" + c.key, "kg", 30, "验证报告")).get("id").asLong();
        refused(newBulk(c, "SF2-" + c.key, "kg", 30, "验证报告"), "已经有半成品");
        refused(call("prod1", "/api/mfg-orders", Map.of("factoryId", c.filler, "fgItemId", id, "stage", "FILLING", "plannedQty", 10)), "是半成品");
        refused(call("purchase1", "/api/purchase-orders", Map.of("supplierId", master.listPartners().stream().filter(p -> p.kind() == PartnerKind.SUPPLIER && p.usable()).findFirst().orElseThrow().id(),
                "expectedDate", today.plusDays(5).toString(), "lines", List.of(Map.of("itemId", id, "qty", 1, "unitPrice", 1)))), "是半成品");
        // 只有一段时只列原料
        long mo = ok(call("prod1", "/api/mfg-orders", Map.of("factoryId", c.maker, "fgItemId", id, "plannedQty", 30))).get("id").asLong();
        JsonNode v = read("prod1", url(mo));
        assertThat(v.toString()).contains("供料" + c.key, "代采" + c.key).doesNotContain("瓶" + c.key);
    }

    /** 走完整条线：配制 → 料体待检、放行 → 灌装厂领用 → 成品放行；追溯、对账、成本都连得上。 */
    @Test
    void oneFactoryMakesTheBulkAnotherFillsIt() throws Exception {
        Case c = withBulk();
        ok(call("purchase1", "/api/supplier-prices", Map.of("supplierId", c.maker, "itemId", c.bulk, "unitPrice", 12, "taxRate", 6, "validFrom", today.toString())));
        ok(call("purchase1", "/api/supplier-prices", Map.of("supplierId", c.filler, "itemId", c.fg, "unitPrice", new BigDecimal("1.5"), "taxRate", 6, "validFrom", today.toString())));
        JsonNode mo = ok(create(c.maker, c, "BULK", 30));
        long id = mo.get("id").asLong();
        assertThat(mo.get("stage").asText()).isEqualTo("BULK");
        assertThat(mo.get("unit").asText()).isEqualTo("kg");
        // 灌装单先下，料体还没有：齐套显示配制中的料体能补足
        long fill = ok(create(c.filler, c, "FILLING", 1000)).get("id").asLong();
        assertThat(row(read("prod1", "/api/planning/kitting"), "moId", "" + fill).toString()).contains("配制中的料体可补足");
        refused(issue(fill), "料体");
        ok(issue(id));
        Batch raw = batches.findByBatchNo("LOT-" + c.key).orElseThrow();
        assertThat(onHand(raw, main)).isEqualByComparingTo("480");
        Batch b = output(ok(complete(id, 30, today, List.of(Map.of("itemId", c.sourced, "extBatchNo", "X-" + c.key, "qty", 10)))));
        assertThat(b.getStatus()).isEqualTo(BatchStatus.QUARANTINE);
        assertThat(b.getItemId()).isEqualTo(c.bulk);
        assertThat(b.getExpDate()).isEqualTo(today.plusDays(30));
        assertThat(read("qa1", "/api/quality/queue").toString()).contains(b.getBatchNo());
        // 没检验放行的料体不能灌装，也不能走成品上市放行
        refused(issue(fill), "料体");
        assertThat(release(b, "RELEASED").status()).isEqualTo(400);
        ok(decide(b, "RELEASED"));
        ok(issue(fill));
        b = batches.findById(b.getId()).orElseThrow();
        assertThat(onHand(b, c.fillerWh)).isEqualByComparingTo("30");
        // 灌装厂在门户看到料体和成分名称，看不到用量比例；配制厂看不到灌装单
        String portal = read("fl-" + c.key, "/api/portal/oem/material-specs").toString();
        assertThat(portal).contains("INCI-A" + c.key + "、INCI-B" + c.key);
        assertThat(read("mk-" + c.key, "/api/portal/oem/orders").findValuesAsText("id")).contains("" + id).doesNotContain("" + fill);
        Batch fg = output(ok(complete(fill, 990, today, List.of())));
        assertThat(fg.getStatus()).isEqualTo(BatchStatus.PENDING_RELEASE);
        ok(release(fg, "RELEASED"));

        // 从原料、代采批号、料体、成品查都连得上，发给客户的只算成品
        JsonNode down = read("qa1", "/api/trace/LOT-" + c.key);
        assertThat(down.get("downstreamOrders").toString()).contains(b.getBatchNo(), fg.getBatchNo());
        assertThat(down.get("finishedBatches").findValuesAsText("batchNo")).containsExactly(fg.getBatchNo());
        assertThat(down.get("affectedBatchNos").toString()).contains(b.getBatchNo(), fg.getBatchNo());
        JsonNode up = read("qa1", "/api/trace/" + fg.getBatchNo());
        assertThat(up.get("upstream").toString()).contains(b.getBatchNo(), "LOT-" + c.key, "BTL-" + c.key, "X-" + c.key);
        assertThat(read("qa1", "/api/trace/" + b.getBatchNo()).get("upstream").toString()).contains("LOT-" + c.key);

        // 两家各算各的：配制 30 kg × 12，灌装 990 瓶 × 1.5
        JsonNode m1 = read("purchase1", "/api/statements/preview?supplierId=" + c.maker + "&periodTo=" + today);
        assertThat(m1.get("lines").size()).isEqualTo(1);
        assertThat(m1.get("lines").get(0).get("amount").decimalValue()).isEqualByComparingTo("360");
        JsonNode m2 = read("purchase1", "/api/statements/preview?supplierId=" + c.filler + "&periodTo=" + today);
        assertThat(m2.get("lines").get(0).get("amount").decimalValue()).isEqualByComparingTo("1485");
        // 料体 = 20 × 100 + 360 = 2360；成品 = 2360 + 1000 × 2 + 1485 = 5845，代采的料在加工费里
        JsonNode cost = row(read("purchase1", "/api/analytics/batch-costs"), "outBatchNo", fg.getBatchNo());
        assertThat(cost.get("totalCost").decimalValue().doubleValue()).isCloseTo(5845, org.assertj.core.api.Assertions.within(0.1));
        assertThat(cost.get("costComplete").asBoolean()).isTrue();
    }

    /** 料体过了使用期限没灌装的按不合格品处理：不能入库、放行过的可以直接判不合格，总览提前提醒。 */
    @Test
    void bulkPastItsUsePeriodCannotBeFilled() throws Exception {
        Case c = withBulk();
        Batch b = bulk(c, 30);
        ok(decide(b, "RELEASED"));
        long fill = ok(create(c.filler, c, "FILLING", 500)).get("id").asLong();
        ok(issue(fill));
        b = batches.findById(b.getId()).orElseThrow();
        b.setExpDate(today.plusDays(3));
        batches.save(b);
        assertThat(read("prod1", "/api/dashboard").toString()).contains("BULK_USE_BY", b.getBatchNo());
        assertThat(decide(b, "REJECTED").status()).isEqualTo(400);
        b = batches.findById(b.getId()).orElseThrow();
        b.setMfgDate(today.minusDays(31));
        b.setExpDate(today.minusDays(1));
        batches.save(b);
        refused(complete(fill, 500, today, List.of()), "使用期限", "不合格品");
        ok(decide(b, "REJECTED"));
        assertThat(batches.findById(b.getId()).orElseThrow().getStatus()).isEqualTo(BatchStatus.REJECTED);
    }

    /** 料体放了一段时间才灌装：生产日期是灌装日期，有效期从料体配制日期算；改灌装日期不建议改有效期。 */
    @Test
    void finishedGoodsExpireFromTheDayTheBulkWasMade() throws Exception {
        Case c = withBulk();
        Batch b = bulk(c, 30);
        ok(decide(b, "RELEASED"));
        b = batches.findById(b.getId()).orElseThrow();
        LocalDate made = today.minusDays(20);
        b.setMfgDate(made);
        b.setExpDate(made.plusDays(30));
        batches.save(b);
        long fill = ok(create(c.filler, c, "FILLING", 1000)).get("id").asLong();
        ok(issue(fill));
        JsonNode sent = row(read("fl-" + c.key, "/api/portal/oem/material-results"), "batchNo", b.getBatchNo());
        assertThat(sent.get("mfgDate").asText()).isEqualTo(made.toString());
        Batch fg = output(ok(complete(fill, 1000, today, List.of())));
        assertThat(fg.getMfgDate()).isEqualTo(today);
        assertThat(fg.getExpDate()).isEqualTo(made.plusMonths(36));
        assertThat(read("qa1", "/api/batch-corrections/" + fg.getId() + "/impact?mfgDate=" + today.minusDays(1)).get("suggestedExpiry").isNull()).isTrue();
        assertThat(read("qa1", "/api/batch-corrections/" + b.getId() + "/impact?mfgDate=" + made.minusDays(1)).get("suggestedExpiry").asText())
                .isEqualTo(made.plusDays(29).toString());
    }

    /** 有效期从哪天算由质量安全负责人改；发过料的灌装单按发料时的设置。 */
    @Test
    void qualityChoosesWhereTheShelfLifeStarts() throws Exception {
        Case c = withBulk();
        Batch b = bulk(c, 30);
        ok(decide(b, "RELEASED"));
        b = batches.findById(b.getId()).orElseThrow();
        LocalDate made = today.minusDays(20);
        b.setMfgDate(made);
        b.setExpDate(made.plusDays(30));
        batches.save(b);
        long before = ok(create(c.filler, c, "FILLING", 400)).get("id").asLong();
        long after = ok(create(c.filler, c, "FILLING", 400)).get("id").asLong();
        ok(issue(before));

        Map<String, Object> filling = Map.of("from", "FILLING", "reason", "稳定性试验用的是放满 30 天的料体", "password", PWD);
        assertThat(call("purchase1", "/api/purchase-rules/shelf-from", filling).status()).isEqualTo(403);
        assertThat(call("admin", "/api/purchase-rules/shelf-from", filling).status()).isEqualTo(403);
        assertThat(call("qso1", "/api/purchase-rules/shelf-from", Map.of("from", "FILLING", "reason", "改", "password", "wrong")).status()).isEqualTo(400);
        JsonNode view = ok(call("qso1", "/api/purchase-rules/shelf-from", filling));
        try {
            assertThat(view.get("fgShelfFrom").asText()).isEqualTo("FILLING");
            assertThat(view.get("shelfFromChanges").get(0).get("before").asText()).isEqualTo("料体配制日期");
            refused(call("qso1", "/api/purchase-rules/shelf-from", filling), "没有变化");

            ok(issue(after));
            JsonNode mine = read("fl-" + c.key, "/api/portal/oem/orders");
            assertThat(row(mine, "id", "" + before).get("shelfFrom").asText()).isEqualTo("BULK");
            assertThat(row(mine, "id", "" + after).get("shelfFrom").asText()).isEqualTo("FILLING");
            assertThat(output(ok(complete(before, 400, today, List.of()))).getExpDate()).isEqualTo(made.plusMonths(36));
            Batch fresh = output(ok(complete(after, 400, today, List.of())));
            assertThat(fresh.getExpDate()).isEqualTo(today.plusMonths(36));
            assertThat(read("qa1", "/api/batch-corrections/" + fresh.getId() + "/impact?mfgDate=" + today.minusDays(1)).get("suggestedExpiry").asText())
                    .isEqualTo(today.minusDays(1).plusMonths(36).toString());
        } finally {
            ok(call("qso1", "/api/purchase-rules/shelf-from", Map.of("from", "BULK", "reason", "改回默认", "password", PWD)));
        }
    }

    /** 出厂的料体也要留样，按重量填；灌装按件填。 */
    @Test
    void factoryRetainsBulkByWeightAndFinishedGoodsByPiece() throws Exception {
        Case c = withBulk();
        long id = ok(create(c.maker, c, "BULK", 30)).get("id").asLong();
        ok(issue(id));
        refused(report("mk-" + c.key, id, 30, null, c), "留样");
        refused(report("mk-" + c.key, id, 30, "30", c), "少于实际产量");
        ok(report("mk-" + c.key, id, 30, "0.25", c));
        JsonNode mo = row(read("mk-" + c.key, "/api/portal/oem/orders"), "id", "" + id);
        assertThat(mo.get("workStage").asText()).isEqualTo("BULK");
        assertThat(mo.get("unit").asText()).isEqualTo("kg");
        assertThat(mo.toString()).contains("\"oemRetainQty\":0.25");

        Batch b = bulk(c, 30);
        ok(decide(b, "RELEASED"));
        long fill = ok(create(c.filler, c, "FILLING", 500)).get("id").asLong();
        ok(issue(fill));
        refused(report("fl-" + c.key, fill, 500, "2.5", c), "请填整数");
        ok(report("fl-" + c.key, fill, 500, "3", c));
    }

    private Reply report(String user, long mo, int qty, String retain, Case c) throws Exception {
        Map<String, Object> m = new HashMap<>(Map.of("actualQty", qty, "mfgDate", today.toString(), "extBatchNo", "P-" + mo, "releaseReportNo", "R-" + mo, "releasedBy", "张三",
                "qsoReviewed", true, "qsoReviewer", "李四", "qsoReviewedDate", today.toString(), "materials",
                user.startsWith("mk-") ? List.of(Map.of("itemId", c.sourced, "extBatchNo", "X-" + c.key, "qty", 10)) : List.of()));
        m.put("oemRetainQty", retain == null ? null : new BigDecimal(retain));
        return call(user, "/api/portal/oem/orders/" + mo + "/report", m);
    }

    /** 合同写明分段的只管那一段；停产召回时，同一产品的配制单也要停。 */
    @Test
    void contractStageAndRecallStopFollowTheProduct() throws Exception {
        Case c = withBulk();
        Map<String, Object> contract = new HashMap<>(Map.of("factoryId", c.maker, "title", "配制合同", "extNo", "HT-" + c.key, "signedOn", today.toString(), "validFrom", today.toString(),
                "validTo", today.plusYears(1).toString(), "rmSupply", "MIXED", "pkSupply", "MIXED", "productIds", List.of(c.fg)));
        contract.put("stages", Map.of("" + c.fg, "BULK"));
        contract.put("recordKeeper", "OEM");
        JsonNode saved = ok(call("purchase1", "/api/oem-contracts", contract));
        assertThat(saved.toString()).contains("料体配制");
        long cid = saved.get("id").asLong();
        as("purchase1", () -> {
            plm.attach(com.cosmetic.scm.domain.OwnerType.OEM_CONTRACT, cid);
            return null;
        });
        ok(call("purchase1", "/api/oem-contracts/" + cid + "/submit", Map.of()));
        ok(call("qso1", "/api/oem-contracts/" + cid + "/approve", Map.of("checked", List.copyOf(com.cosmetic.scm.oemcontract.OemContractService.CLAUSES.keySet()), "password", PWD)));
        String check = "/api/oem-contracts/check?factoryId=" + c.maker + "&fgItemId=" + c.fg + "&stage=";
        assertThat(read("prod1", check + "BULK").get("covered").asBoolean()).isTrue();
        assertThat(read("prod1", check + "FILLING").get("covered").asBoolean()).isFalse();
        String ready = "/api/mfg-orders/readiness?factoryId=" + c.maker + "&fgItemId=" + c.fg + "&stage=";
        assertThat(read("prod1", ready + "BULK").toString()).contains("料体配制").doesNotContain("没有覆盖这个成品");
        assertThat(read("prod1", ready + "FILLING").toString()).contains("没有覆盖这个成品（灌装和包装）");

        Batch b = bulk(c, 30);
        ok(decide(b, "RELEASED"));
        long fill = ok(create(c.filler, c, "FILLING", 990)).get("id").asLong();
        ok(issue(fill));
        Batch fg = output(ok(complete(fill, 990, today, List.of())));
        ok(release(fg, "RELEASED"));
        long customer = master.listPartners().stream().filter(p -> p.kind() == PartnerKind.CUSTOMER).findFirst().orElseThrow().id();
        ok(call("sales1", "/api/sales-orders", Map.of("customerId", customer, "warehouseId", main, "minShelfRatio", 0, "lines", List.of(Map.of("itemId", c.fg, "qty", 10, "unitPrice", 1)))));
        long open = ok(create(c.maker, c, "BULK", 10)).get("id").asLong();
        ok(call("qso1", "/api/recalls", Map.of("batchNo", fg.getBatchNo(), "reason", "异味", "password", PWD, "stopProduction", true)));
        refused(issue(open), "正在召回");
        refused(create(c.maker, c, "BULK", 10), "正在召回");
        assertThat(row(read("mk-" + c.key, "/api/portal/oem/orders"), "id", "" + open).get("recallStops").size()).isEqualTo(1);
    }
}
