package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.AuditResult;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.SupplyMode;
import com.cosmetic.scm.domain.TxnType;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchGenealogy;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.GenealogyRepository;
import com.cosmetic.scm.inventory.InventoryService;
import com.cosmetic.scm.inventory.OpeningStockService;
import com.cosmetic.scm.inventory.Stock;
import com.cosmetic.scm.inventory.StockRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterDtos;
import com.cosmetic.scm.master.MasterImportService;
import com.cosmetic.scm.master.MasterService;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.qms.DeviationRepository;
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
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 受托厂手里的物料（V93）：到货签收和差异处理、余料留厂给下一张单用、对账、退回和销毁、停止委托后的清点。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-oem-materials;MODE=MySQL;DB_CLOSE_DELAY=-1")
class OemMaterialTest {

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
    @Autowired GenealogyRepository genealogy;
    @Autowired UserRepository users;
    @Autowired UserService userService;
    @Autowired MfgOrderRepository orders;
    @Autowired DeviationRepository deviations;
    @Autowired InventoryService inventory;
    @Autowired TransactionTemplate tx;
    @Autowired com.cosmetic.scm.oemsupervision.OemChangeRepository oemChanges;

    private final LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
    private final Map<String, String> tokens = new HashMap<>();
    private long main;
    private int seq;

    /** 一家受托厂和它的寄存仓、门户账号，一个成品（一种品牌供料、一种工厂代采），自有仓里有 500 kg 供料。 */
    private record Case(long factory, long consignment, long supplied, long sourced, long fg, String key) {
        String portal() {
            return "oem-" + key;
        }
    }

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
                    .content(json.writeValueAsString(Map.of("username", user, "password", PWD)))).andReturn().getResponse().getContentAsString()).get("token").asText());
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

    private Case newCase(boolean portal) {
        String k = "K" + (++seq);
        long[] ids = as("admin", () -> {
            Long f = master.createPartner(new MasterDtos.PartnerReq("OEM-" + k, "受托厂" + k, PartnerKind.OEM, "LIC-" + k, today.plusYears(2), "护肤类", k, null, 0, null, null, true, false)).id();
            suppliers.qualify(f);
            Long w = master.createWarehouse(new MasterDtos.WarehouseReq("WH-" + k, "寄存仓" + k, WarehouseKind.OEM, f)).id();
            Item rm = master.createItem(new MasterDtos.ItemReq("RM-" + k, "供料" + k, ItemType.RM, "kg", null, null, false, 24, null, null, true, new BigDecimal("100"), null));
            Item ext = master.createItem(new MasterDtos.ItemReq("RX-" + k, "代采" + k, ItemType.RM, "kg", null, null, false, 24, null, null, true, new BigDecimal("50"), null));
            Item fg = master.createItem(new MasterDtos.ItemReq("FG-" + k, "成品" + k, ItemType.FG, "瓶", null, null, false, 36, "备案-" + k, new BigDecimal("30"), true, new BigDecimal("20"), null));
            imports.importBoms(new MasterImportService.BomImportReq(List.of(
                    new MasterImportService.BomImportRow("FG-" + k, "RM-" + k, new BigDecimal("0.1"), SupplyMode.BRAND),
                    new MasterImportService.BomImportRow("FG-" + k, "RX-" + k, new BigDecimal("0.05"), SupplyMode.OEM)), false));
            plm.approveFirst();
            if (portal) {
                userService.newUser("oem-" + k, "oem-" + k, PWD, EnumSet.of(Role.OEM_PORTAL), f, false);
            }
            return new long[] {f, w, rm.getId(), ext.getId(), fg.getId()};
        });
        as("qso1", () -> {
            assertThat(opening.run(new OpeningStockService.OpeningReq(List.of(new OpeningStockService.OpeningRow("RM-" + k, "LOT-" + k, "SUP-" + k, today.minusDays(10),
                    today.plusMonths(18), "WH-MAIN", new BigDecimal("500"), BatchStatus.RELEASED, null, "COA", null, null)), false, null),
                    users.findByUsername("qso1").orElseThrow()).errors()).isEmpty();
            return null;
        });
        return new Case(ids[0], ids[1], ids[2], ids[3], ids[4], k);
    }

    /** 计划 100 瓶：发供料 10 kg 到寄存仓。 */
    private long order(Case c, boolean issue) throws Exception {
        long id = ok(call("prod1", "/api/mfg-orders", Map.of("factoryId", c.factory, "fgItemId", c.fg, "plannedQty", 100, "plannedDate", today.plusDays(10).toString()))).get("id").asLong();
        if (issue) {
            ok(call("prod1", url(id) + "/issue", Map.of()));
        }
        return id;
    }

    private static String url(long mo) {
        return "/api/mfg-orders/" + mo;
    }

    private static Map<String, Object> lot(long item, String no, Object qty) {
        return Map.of("itemId", item, "extBatchNo", no, "qty", qty);
    }

    private Map<String, Object> report(LocalDate mfg, List<Map<String, Object>> lots, Object... extra) {
        return with(Map.of("actualQty", 100, "mfgDate", mfg.toString(), "extBatchNo", "F-1", "releaseReportNo", "R-1", "releasedBy", "张三",
                "qsoReviewed", true, "qsoReviewer", "李四", "materials", lots, "oemRetainQty", 3), "qsoReviewedDate", today.toString(), extra);
    }

    private Map<String, Object> done(Object qty, LocalDate mfg, List<Map<String, Object>> lots, Object... extra) {
        return with(Map.of("actualQty", qty, "mfgDate", mfg.toString(), "extBatchNo", "F-1", "warehouseId", main, "oemReleased", true, "extMaterials", lots), "receivedQty", null, extra);
    }

    private static Map<String, Object> with(Map<String, Object> base, String key, Object value, Object... extra) {
        Map<String, Object> m = new HashMap<>(base);
        m.put(key, value);
        for (int i = 0; i < extra.length; i += 2) {
            m.put((String) extra[i], extra[i + 1]);
        }
        return m;
    }

    private Reply submit(Case c, long mo, Map<String, Object> body) throws Exception {
        return call(c.portal(), "/api/portal/oem/orders/" + mo + "/report", body);
    }

    private Reply complete(long mo, Map<String, Object> body) throws Exception {
        return call("prod1", url(mo) + "/complete", body);
    }

    private Batch output(JsonNode mo) {
        return batches.findByBatchNo(mo.get("outBatchNo").asText()).orElseThrow();
    }

    private Reply release(Batch b, String decision) throws Exception {
        return call("qso1", "/api/quality/batches/" + b.getId() + "/market-release", Map.of("decision", decision, "reportNo", "FR-1", "note", "核对过",
                "oemReleaseReviewed", true, "inspectionPassed", true, "recordsComplete", true, "consistentWithFiling", true, "retainQty", 3, "retainLocation", "A1", "password", PWD));
    }

    private Batch supplied(Case c) {
        return batches.findByBatchNo("LOT-" + c.key).orElseThrow();
    }

    private BigDecimal onHand(Batch b, long warehouse) {
        return stocks.findByBatchId(b.getId()).stream().filter(s -> s.getWarehouseId() == warehouse).map(Stock::getQty).findFirst().orElse(BigDecimal.ZERO);
    }

    private String audits(String text) throws Exception {
        return send("qso1", get("/api/audit").param("q", text)).text();
    }

    private Map<String, Object> loss(Batch b, Object qty) {
        return Map.of("batchId", b.getId(), "qty", qty, "reason", "受托厂打翻", "password", PWD);
    }

    private static final String HUB = "/api/oem-materials";
    private static final String PORTAL = "/api/portal/oem/materials";

    private static JsonNode find(JsonNode list, String field, String value) {
        for (JsonNode n : list) {
            if (value.equals(n.path(field).asText())) {
                return n;
            }
        }
        return null;
    }

    private String moNo(long mo) {
        return orders.findById(mo).orElseThrow().getMoNo();
    }

    private Map<String, Object> signBody(JsonNode waiting, Object qty, boolean problem, String note) {
        return Map.of("receivedOn", today.toString(), "lines", List.of(with(Map.of("issueId", waiting.get("issueId").asLong(), "receivedQty", qty, "hasProblem", problem), "problemNote", note)));
    }

    private JsonNode waiting(String user, long mo) throws Exception {
        return find(read(user, user.startsWith("oem-") ? PORTAL : HUB).get("waiting"), "moNo", moNo(mo));
    }

    private JsonNode ledger(Case c) throws Exception {
        return find(read("prod1", "/api/mfg-orders/oem-consignment"), "batchNo", "LOT-" + c.key);
    }

    private Map<String, Object> leftover(Case c, Object qty) {
        return Map.of("batchId", supplied(c).getId(), "qty", qty);
    }

    private String todos() throws Exception {
        return read("qa1", "/api/dashboard").get("todos").toString();
    }

    @Test
    void factorySignsForMaterialAndShortageBecomesLoss() throws Exception {
        Case c = newCase(true);
        Case other = newCase(true);
        long mo = order(c, true);
        JsonNode w = waiting(c.portal(), mo);
        assertThat(w.get("sentQty").decimalValue()).isEqualByComparingTo("10");
        String url = PORTAL + "/receipts/" + mo;
        assertThat(waiting(other.portal(), mo)).isNull();
        assertThat(call(other.portal(), url, signBody(w, 10, false, null)).status()).isEqualTo(404);
        refused(call(c.portal(), url, signBody(w, 8, false, null)), "数量不符", "写明情况");
        refused(call(c.portal(), url, with(signBody(w, 10, false, null), "receivedOn", today.minusDays(1).toString())), "不能早于");
        JsonNode mine = ok(call(c.portal(), url, signBody(w, 8, false, "少一袋 2 kg")));
        assertThat(mine.get("waiting")).isEmpty();
        refused(call(c.portal(), url, signBody(w, 10, false, null)), "已经签收过");

        // 差异没处理：不能完工、不能取消；处理只给质量部门
        var lots = List.of(lot(c.sourced, "A", 5));
        refused(complete(mo, done(100, today, lots)), "差异还没处理");
        refused(call("prod1", url(mo) + "/cancel", Map.of("reason", "取消")), "差异还没处理");
        assertThat(todos()).contains("OEM_RECEIPT_DIFF");
        JsonNode r = find(read("qa1", HUB).get("receipts"), "moNo", moNo(mo));
        assertThat(r.get("canRegisterLoss").asBoolean()).isTrue();
        String resolve = HUB + "/receipts/" + mo + "/" + r.get("id").asLong() + "/resolve";
        Map<String, Object> body = Map.of("resolution", "LOSS", "note", "物流丢失，已核对签收单", "password", PWD);
        assertThat(call("prod1", resolve, body).status()).isEqualTo(403);
        refused(call("qa1", resolve, with(body, "password", "wrong")), "密码");
        JsonNode done = find(ok(call("qa1", resolve, body)).get("receipts"), "moNo", moNo(mo));
        assertThat(done.get("open").asBoolean()).isFalse();
        assertThat(done.get("resolutionLabel").asText()).isEqualTo("登记损耗");
        assertThat(onHand(supplied(c), c.consignment)).isEqualByComparingTo("8");
        refused(call("qa1", resolve, body), "已经处理过");
        ok(complete(mo, done(100, today, lots, "balanceNote", "到货少 2 kg")));
        assertThat(onHand(supplied(c), c.consignment)).isZero();
        assertThat(read("prod1", "/api/mfg-orders/" + mo).get("issueLogs").findValuesAsText("issueTypeLabel")).containsExactly("首次发料", "寄存仓损耗");
    }

    @Test
    void damagedGoodsNeedAnExplanationAndOfflineSigningNamesTheReceiver() throws Exception {
        Case c = newCase(false);
        long mo = order(c, true);
        JsonNode w = waiting("prod1", mo);
        String url = HUB + "/receipts/" + mo;
        refused(call("prod1", url, signBody(w, 10, true, "外包装破损")), "签收人");
        assertThat(call("sales1", url, with(signBody(w, 10, true, "外包装破损"), "receiver", "王师傅")).status()).isEqualTo(403);
        assertThat(send("sales1", get(HUB)).status()).isEqualTo(403);
        ok(call("prod1", url, with(signBody(w, 10, true, "外包装破损"), "receiver", "王师傅")));
        JsonNode r = find(read("qa1", HUB).get("receipts"), "moNo", moNo(mo));
        assertThat(r.get("methodLabel").asText()).isEqualTo("线下登记");
        String resolve = HUB + "/receipts/" + mo + "/" + r.get("id").asLong() + "/resolve";
        refused(call("qa1", resolve, Map.of("resolution", "LOSS", "note", "破损", "password", PWD)), "核实说明");
        ok(call("qa1", resolve, Map.of("resolution", "EXPLAINED", "note", "内袋完好，可以用", "password", PWD)));
        ok(complete(mo, done(100, today, List.of(lot(c.sourced, "A", 5)))));
        assertThat(audits(moNo(mo))).contains("处理品牌供料签收差异");
    }

    /** 完工时留下的料，下一张单先用它，自有仓只补差额；用过的批次照样追溯得到。 */
    @Test
    void leftoverStaysAtTheFactoryAndFeedsTheNextOrder() throws Exception {
        Case c = newCase(true);
        Batch rm = supplied(c);
        var lots = List.of(lot(c.sourced, "A", 5));
        long first = order(c, true);
        ok(call("prod1", url(first) + "/supplement", Map.of("itemId", c.supplied, "qty", 4, "reason", "多备一些")));
        assertThat(onHand(rm, c.consignment)).isEqualByComparingTo("14");

        refused(submit(c, first, report(today, lots, "leftovers", List.of(leftover(c, 15)))), "只发了 14");
        refused(submit(c, first, report(today, lots, "leftovers", List.of(Map.of("batchId", supplied(newCase(false)).getId(), "qty", 1)))), "不是 " + moNo(first));
        assertThat(ok(submit(c, first, report(today, lots, "leftovers", List.of(leftover(c, 4))))).at("/reports/0/leftovers/0/qty").decimalValue()).isEqualByComparingTo("4");
        refused(complete(first, done(100, today, lots)), "留厂余料申报 LOT-" + c.key + "×4，登记 没有填");
        refused(complete(first, done(100, today, lots, "leftovers", List.of(leftover(c, 5)))), "登记 LOT-" + c.key + "×5");
        Batch out = output(ok(complete(first, done(100, today, lots, "leftovers", List.of(leftover(c, 4))))));
        assertThat(onHand(rm, c.consignment)).isEqualByComparingTo("4");
        assertThat(genealogy.findByChildBatchId(out.getId()).stream().filter(g -> rm.getId().equals(g.getParentBatchId())).findFirst().orElseThrow().getQty()).isEqualByComparingTo("10");
        assertThat(ledger(c).get("free").decimalValue()).isEqualByComparingTo("4");
        assertThat(ledger(c).get("reusable").asBoolean()).isTrue();

        BigDecimal own = onHand(rm, main);
        long second = order(c, false);
        JsonNode preview = read("prod1", url(second)).at("/requirements/0/picks");
        assertThat(preview.findValuesAsText("warehouseName")).containsExactly("寄存仓" + c.key, preview.get(1).get("warehouseName").asText());
        assertThat(preview.get(0).get("qty").decimalValue()).isEqualByComparingTo("4");
        ok(call("prod1", url(second) + "/issue", Map.of()));
        assertThat(onHand(rm, main)).isEqualByComparingTo(own.subtract(new BigDecimal("6")));
        assertThat(onHand(rm, c.consignment)).isEqualByComparingTo("10");
        assertThat(ledger(c).get("free").decimalValue()).isZero();
        // 只有从自有仓发的 6 要签收
        assertThat(waiting(c.portal(), second).get("sentQty").decimalValue()).isEqualByComparingTo("6");
        // 取消：自有仓发的退回，原来的余料还在厂里
        ok(call("prod1", url(second) + "/cancel", Map.of("reason", "改期")));
        assertThat(onHand(rm, main)).isEqualByComparingTo(own);
        assertThat(ledger(c).get("free").decimalValue()).isEqualByComparingTo("4");

        long third = order(c, true);
        // 退库时选留在厂里，和退回用余料发的那部分，库存都不动
        ok(call("prod1", url(third) + "/return-material", Map.of("batchId", rm.getId(), "warehouseId", main, "qty", 1, "reason", "用不完", "keepAtFactory", true)));
        ok(call("prod1", url(third) + "/return-material", Map.of("batchId", rm.getId(), "warehouseId", c.consignment, "qty", 1, "reason", "用不完")));
        assertThat(onHand(rm, c.consignment)).isEqualByComparingTo("10");
        assertThat(ledger(c).get("free").decimalValue()).isEqualByComparingTo("2");
        ok(call("qa1", url(third) + "/scrap", Map.of("reason", "配错料", "password", PWD)));
        assertThat(onHand(rm, c.consignment)).isEqualByComparingTo("2");
        assertThat(genealogyTrace(rm)).contains(out.getBatchNo());
    }

    private String genealogyTrace(Batch b) throws Exception {
        return send("qa1", get("/api/trace/search").param("q", b.getBatchNo())).text() + send("qa1", get("/api/trace/" + b.getBatchNo())).text();
    }

    /** 冻结、过期的余料不能给下一张单用。 */
    @Test
    void frozenLeftoverIsSkipped() throws Exception {
        Case c = newCase(false);
        long first = order(c, true);
        ok(call("prod1", url(first) + "/supplement", Map.of("itemId", c.supplied, "qty", 3, "reason", "多备")));
        ok(complete(first, done(100, today, List.of(lot(c.sourced, "A", 5)), "leftovers", List.of(leftover(c, 3)))));
        as("admin", () -> tx.execute(t -> {
            Batch b = batches.findById(supplied(c).getId()).orElseThrow();
            b.setStatus(BatchStatus.FROZEN);
            return batches.save(b);
        }));
        assertThat(ledger(c).get("reusable").asBoolean()).isFalse();
        assertThat(ledger(c).get("free").decimalValue()).isEqualByComparingTo("3");
        long second = order(c, false);
        refused(call("prod1", url(second) + "/issue", Map.of()), "缺 10");
    }

    @Test
    void countsMustCoverEveryBatchAndDifferencesAreResolvedOnce() throws Exception {
        Case c = newCase(true);
        Case other = newCase(true);
        long mo = order(c, true);
        ok(call("prod1", url(mo) + "/supplement", Map.of("itemId", c.supplied, "qty", 5, "reason", "多备")));
        ok(complete(mo, done(100, today, List.of(lot(c.sourced, "A", 5)), "leftovers", List.of(leftover(c, 5)))));
        Batch rm = supplied(c);
        String url = PORTAL + "/counts";
        var body = with(Map.of("warehouseId", c.consignment, "countedOn", today.toString()), "lines", List.of(Map.of("batchId", rm.getId(), "countedQty", 4)));
        assertThat(call(other.portal(), url, body).status()).isEqualTo(404);
        refused(call(c.portal(), url, with(body, "lines", List.of())), "刷新", rm.getBatchNo());
        refused(call(c.portal(), url, with(body, "countedOn", today.minusDays(1).toString())), "有过出入库");
        JsonNode mine = ok(call(c.portal(), url, body));
        assertThat(mine.at("/counts/0/status").asText()).isEqualTo("PENDING");
        assertThat(mine.at("/sites/0/countPending").asBoolean()).isTrue();
        assertThat(mine.get("moves").findValuesAsText("batchNo")).containsOnly(rm.getBatchNo());
        refused(call(c.portal(), url, body), "差异还没处理");
        assertThat(todos()).contains("OEM_COUNT_DIFF");

        long id = mine.at("/counts/0/id").asLong();
        long line = mine.at("/counts/0/lines/0/id").asLong();
        String resolve = HUB + "/counts/" + id + "/resolve";
        refused(call("qa1", resolve, Map.of("lines", List.of(), "note", "少料", "password", PWD)), "每个有差异的批次");
        refused(call("qa1", resolve, Map.of("lines", List.of(Map.of("lineId", line, "resolution", "EXPLAINED")), "note", "少料", "password", PWD)), "写明核实情况");
        ok(call("qa1", resolve, Map.of("lines", List.of(Map.of("lineId", line, "resolution", "ADJUST")), "note", "称量误差", "password", PWD)));
        assertThat(onHand(rm, c.consignment)).isEqualByComparingTo("4");
        refused(call("qa1", resolve, Map.of("lines", List.of(Map.of("lineId", line, "resolution", "ADJUST")), "note", "称量误差", "password", PWD)), "差异已处理");

        ok(call(c.portal(), url, body));
        refused(call(c.portal(), url, body), "已经对过账");
        assertThat(read(c.portal(), PORTAL).at("/sites/0/nextCountOn").asText()).isEqualTo(today.plusMonths(3).toString());

        // 记在没完工单子上的料不能靠对账调少
        long next = order(c, true);
        assertThat(onHand(rm, c.consignment)).isEqualByComparingTo("10");
        JsonNode offline = ok(call("qa1", HUB + "/counts", with(body, "lines", List.of(Map.of("batchId", rm.getId(), "countedQty", 9)), "counter", "李工", "extraNote", "多两卷不干胶")));
        JsonNode pending = find(offline.get("counts"), "status", "PENDING");
        refused(call("qa1", HUB + "/counts/" + pending.get("id").asLong() + "/resolve", Map.of("lines", List.of(Map.of("lineId", pending.at("/lines/0/id").asLong(), "resolution", "ADJUST")),
                "note", "少料", "password", PWD)), moNo(next), "登记损耗");
        assertThat(onHand(rm, c.consignment)).isEqualByComparingTo("10");
    }

    @Test
    void leftoversAreReturnedOrDestroyedAndStoppedFactoriesAreCleared() throws Exception {
        Case c = newCase(false);
        long mo = order(c, true);
        Batch rm = supplied(c);
        ok(call("prod1", url(mo) + "/supplement", Map.of("itemId", c.supplied, "qty", 6, "reason", "多备")));
        var back = with(Map.of("warehouseId", c.consignment, "toWarehouseId", main, "handledOn", today.toString(), "reason", "用不上"), "lines", List.of(Map.of("batchId", rm.getId(), "qty", 1)));
        refused(call("prod1", HUB + "/returns", back), moNo(mo));
        ok(complete(mo, done(100, today, List.of(lot(c.sourced, "A", 5)), "leftovers", List.of(leftover(c, 6)))));

        String no = as("admin", () -> tx.execute(t -> {
            var x = new com.cosmetic.scm.oemsupervision.OemChange();
            x.setChangeNo("CHG-" + c.key);
            x.setFactoryId(c.factory);
            x.setFoundOn(today);
            x.setChangeTypes("OTHER");
            x.setSource(com.cosmetic.scm.domain.OemChangeSource.values()[0]);
            x.setDescription("关停");
            x.setStatus(com.cosmetic.scm.domain.OemChangeStatus.STOPPED);
            x.setAssessedAt(java.time.LocalDateTime.now());
            x.setCreatedBy("qa1");
            x.setCreatedAt(java.time.LocalDateTime.now());
            return oemChanges.save(x).getChangeNo();
        }));
        assertThat(todos()).contains("OEM_STOPPED_MATERIAL", no);

        BigDecimal own = onHand(rm, main);
        ok(call("prod1", HUB + "/returns", back));
        assertThat(onHand(rm, main)).isEqualByComparingTo(own.add(BigDecimal.ONE));
        var destroy = with(Map.of("warehouseId", c.consignment, "handledOn", today.toString(), "reason", "停止委托", "methodNote", "粉碎后交环保公司", "witness", "赵工、李工", "password", PWD),
                "lines", List.of(Map.of("batchId", rm.getId(), "qty", 5)));
        assertThat(call("prod1", HUB + "/destroys", destroy).status()).isEqualTo(403);
        refused(call("qa1", HUB + "/destroys", with(destroy, "witness", "")), "见证人");
        JsonNode view = ok(call("qa1", HUB + "/destroys", destroy));
        assertThat(view.at("/disposals/0/proofMissing").asBoolean()).isTrue();
        assertThat(onHand(rm, c.consignment)).isZero();
        assertThat(todos()).contains("OEM_DESTROY_PROOF").doesNotContain("OEM_STOPPED_MATERIAL");
        for (String key : List.of("oem-material-receipts", "oem-material-counts", "oem-material-disposals", "oem-consignment")) {
            assertThat(mvc.perform(get("/api/reports/" + key).header("Authorization", "Bearer " + tokens.get("qa1"))).andReturn().getResponse().getStatus()).as(key).isEqualTo(200);
            assertThat(send("sales1", get("/api/reports/" + key)).status()).as(key).isEqualTo(403);
        }
    }
}
