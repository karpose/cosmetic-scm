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
 * 委托生产评审查出的 12 处缺陷的回归：代采批号都进谱系、寄存仓损耗、整批报废、和受托厂申报的差异、品牌供料全退、
 * 冻结成品判不合格、生产日期、加工费改价签批和对账确认、准时率、生产方提醒、门户数据、停止委托后的合同。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-oem-integrity;MODE=MySQL;DB_CLOSE_DELAY=-1")
class OemOrderIntegrityTest {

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

    /** 1：一种代采物料用了两个批号，两个都要能追溯到成品。 */
    @Test
    void everyFactoryLotIsTraceable() throws Exception {
        Case c = newCase(true);
        long mo = order(c, true);
        refused(submit(c, mo, report(today, List.of())), "代采" + c.key);
        refused(submit(c, mo, report(today, List.of(lot(c.sourced, "A-" + c.key, 3), lot(c.sourced, "A-" + c.key + " ", 2)))), "两行");
        var lots = List.of(lot(c.sourced, "A-" + c.key, 3), lot(c.sourced, "B-" + c.key, 2));
        assertThat(ok(submit(c, mo, report(today, lots))).at("/reports/0/materials")).hasSize(2);
        Batch out = output(ok(complete(mo, done(100, today, lots))));
        assertThat(genealogy.findByChildBatchId(out.getId()).stream().map(BatchGenealogy::getExtBatchNo)).contains("A-" + c.key, "B-" + c.key);
        for (String no : List.of("A-", "B-")) {
            assertThat(send("qa1", get("/api/trace/search").param("q", no + c.key)).text()).contains(out.getBatchNo());
        }
        JsonNode req = read("prod1", url(mo)).at("/requirements/1");
        assertThat(req.get("extLots")).hasSize(2);
        assertThat(req.get("extBatchNo").asText()).isEqualTo("A-" + c.key + "、B-" + c.key);
        assertThat(req.get("extQty").decimalValue()).isEqualByComparingTo("5");
    }

    /** 2：寄存仓里的料报废、盘亏要记到单子上，完工按剩下的核销。 */
    @Test
    void lossInTheConsignmentWarehouseBelongsToTheOrder() throws Exception {
        Case c = newCase(false);
        long mo = order(c, true);
        String moNo = orders.findById(mo).orElseThrow().getMoNo();
        Batch rm = supplied(c);
        var line = List.of(Map.of("batchId", rm.getId(), "qty", 1));
        refused(call("qa1", "/api/inventory-docs/scrap", Map.of("warehouseId", c.consignment, "reason", "打翻", "password", PWD, "lines", line)), moNo, "登记损耗");
        refused(call("prod1", "/api/inventory-docs/transfer", Map.of("fromWarehouseId", c.consignment, "toWarehouseId", main, "reason", "调回", "lines", line)), moNo, "余料退库");
        refused(call("prod1", "/api/inventory-docs/adjust", Map.of("warehouseId", c.consignment, "reason", "盘点", "lines", List.of(Map.of("batchId", rm.getId(), "countedQty", 9)))), moNo);
        assertThat(onHand(rm, c.consignment)).isEqualByComparingTo("10");

        assertThat(call("prod1", url(mo) + "/material-loss", loss(rm, 1)).status()).isEqualTo(403);
        refused(call("qa1", url(mo) + "/material-loss", loss(rm, 11)), "只剩 10");
        JsonNode d = ok(call("qa1", url(mo) + "/material-loss", loss(rm, 1)));
        assertThat(d.get("issueLogs").findValuesAsText("issueTypeLabel")).containsExactly("首次发料", "寄存仓损耗");
        assertThat(onHand(rm, c.consignment)).isEqualByComparingTo("9");
        // 报废损益照样能看到这一笔
        assertThat(send("prod1", get("/api/inventory-docs")).text()).contains(moNo + " 损耗：受托厂打翻");

        // 盘盈的不属于任何单子，可以自由处理
        ok(call("prod1", "/api/inventory-docs/adjust", Map.of("warehouseId", c.consignment, "reason", "盘点", "lines", List.of(Map.of("batchId", rm.getId(), "countedQty", 9.5)))));
        ok(call("qa1", "/api/inventory-docs/scrap", Map.of("warehouseId", c.consignment, "reason", "多出来的", "password", PWD, "lines", List.of(Map.of("batchId", rm.getId(), "qty", 0.5)))));

        refused(complete(mo, done(100, today, List.of(lot(c.sourced, "A", 5)))), "净发料 9", "理论用量 10");
        Batch out = output(ok(complete(mo, done(100, today, List.of(lot(c.sourced, "A", 5)), "balanceNote", "报损 1 kg，实际投料少"))));
        assertThat(onHand(rm, c.consignment)).isZero();
        assertThat(genealogy.findByChildBatchId(out.getId()).stream().filter(g -> rm.getId().equals(g.getParentBatchId())).findFirst().orElseThrow().getQty()).isEqualByComparingTo("9");
        // 损耗也是用掉的料：超耗台账按发出去的 10 算
        JsonNode variance = read("prod1", "/api/mfg-orders/material-variance").get("rows");
        for (JsonNode r : variance) {
            if (r.get("moId").asLong() == mo) {
                assertThat(r.get("netIssuedQty").decimalValue()).isEqualByComparingTo("10");
            }
        }
    }

    /** 2：升级前已经在库存作业里扣掉的，登记到单子上时不再扣第二次。 */
    @Test
    void lossAlreadyTakenFromStockIsOnlyRecorded() throws Exception {
        Case c = newCase(false);
        long mo = order(c, true);
        Batch rm = supplied(c);
        // 升级前报废过 2 kg：库存 8，单子上还是 10
        as("qa1", () -> tx.execute(t -> {
            inventory.change(inventory.batch(rm.getId()), c.consignment, new BigDecimal("-2"), TxnType.SCRAP, "SC-OLD");
            return null;
        }));
        var body = done(100, today, List.of(lot(c.sourced, "A", 5)), "balanceNote", "报损");
        refused(complete(mo, body), "只有 8", "登记损耗");
        ok(call("qa1", url(mo) + "/material-loss", loss(rm, 3)));
        assertThat(onHand(rm, c.consignment)).isEqualByComparingTo("7");
        ok(complete(mo, body));
        assertThat(onHand(rm, c.consignment)).isZero();
    }

    /** 3：整批在工厂报废，料核销掉，生成重大偏差，不进对账。 */
    @Test
    void wholeBatchCanBeScrapped() throws Exception {
        Case c = newCase(true);
        long planned = order(c, false);
        refused(call("qa1", url(planned) + "/scrap", Map.of("reason", "报废", "password", PWD)), "直接取消");
        long mo = order(c, true);
        Batch rm = supplied(c);
        ok(call(c.portal(), "/api/portal/oem/orders/" + mo + "/progress", Map.of("stage", "PRODUCING")));
        refused(call("prod1", url(mo) + "/cancel", Map.of("reason", "整批报废")), "生产中");
        ok(submit(c, mo, report(today, List.of(lot(c.sourced, "A", 5)))));
        refused(call("qa1", url(mo) + "/scrap", Map.of("reason", "乳化失败", "password", PWD)), "已申报完工");
        ok(call("prod1", url(mo) + "/oem/return", Map.of("note", "实际整批报废")));
        assertThat(call("prod1", url(mo) + "/scrap", Map.of("reason", "乳化失败", "password", PWD)).status()).isEqualTo(403);
        refused(call("qa1", url(mo) + "/scrap", Map.of("reason", "乳化失败", "password", "wrong")), "密码");

        JsonNode d = ok(call("qa1", url(mo) + "/scrap", Map.of("reason", "乳化失败", "password", PWD)));
        assertThat(d.at("/mo/statusLabel").asText()).isEqualTo("整批报废");
        assertThat(d.at("/mo/scrapReason").asText()).isEqualTo("乳化失败");
        assertThat(onHand(rm, c.consignment)).isZero();
        assertThat(deviations.findByMoId(mo)).singleElement().satisfies(x -> assertThat(x.getTitle()).contains("整批报废"));
        // 发料明细保留：按物料批号还能查到用在这张单上
        assertThat(send("qa1", get("/api/trace/" + rm.getBatchNo())).text()).contains("整批报废");
        refused(call("qa1", url(mo) + "/scrap", Map.of("reason", "再来一次", "password", PWD)), "整批报废");
        refused(call(c.portal(), "/api/portal/oem/orders/" + mo + "/progress", Map.of("stage", "TESTING")), "不再回传进度");
        refused(submit(c, mo, report(today, List.of(lot(c.sourced, "A", 5)))), "不能再申报完工");
        refused(call("purchase1", url(mo) + "/processing-fee", Map.of("processingUnitFee", 2)), "整批报废");
        assertThat(read("purchase1", "/api/statements/preview?supplierId=" + c.factory + "&periodTo=" + today).get("lines")).isEmpty();
        ok(send("qso1", get("/api/dashboard")));
    }

    /** 4：和受托厂申报不一致的要写原因并留记录；退回后没有重新申报的不能完工。 */
    @Test
    void differencesFromTheFactoryReportNeedAReason() throws Exception {
        Case c = newCase(true);
        long mo = order(c, true);
        ok(submit(c, mo, report(today, List.of(lot(c.sourced, "REAL", 5)))));
        var changed = done(98, today, List.of(lot(c.sourced, "OTHER", 5)));
        refused(complete(mo, changed), "实际产量申报 100，登记 98", "申报 REAL×5，登记 OTHER×5");
        changed.put("diffNote", "到货清点 98，批号以实物标签为准");
        String no = ok(complete(mo, changed)).get("outBatchNo").asText();
        JsonNode r = read("prod1", url(mo) + "/oem").at("/reports/0");
        assertThat(r.get("status").asText()).isEqualTo("ACCEPTED");
        assertThat(r.get("acceptDiff").asText()).contains("98", "OTHER");
        assertThat(r.get("acceptNote").asText()).contains("到货清点");
        assertThat(audits(no)).contains("和受托厂申报不一致", "到货清点 98");
        assertThat(read(c.portal(), "/api/portal/oem/orders").at("/0/reports/0/acceptDiff").asText()).contains("98");

        long again = order(c, true);
        var lots = List.of(lot(c.sourced, "REAL", 5));
        ok(submit(c, again, report(today, lots)));
        ok(call("prod1", url(again) + "/oem/return", Map.of("note", "检验报告不对")));
        refused(complete(again, done(100, today, lots)), "还没有重新申报");
        ok(submit(c, again, report(today, lots)));
        ok(complete(again, done(100, today, lots)));
    }

    /** 5：品牌供料全部退掉以后不能完工。 */
    @Test
    void cannotCompleteAfterReturningAllBrandMaterial() throws Exception {
        Case c = newCase(false);
        long mo = order(c, true);
        ok(call("prod1", url(mo) + "/return-material", Map.of("batchId", supplied(c).getId(), "warehouseId", main, "qty", 10, "reason", "全退")));
        var body = done(100, today, List.of(lot(c.sourced, "A", 5)), "balanceNote", "说明");
        refused(complete(mo, body), "供料" + c.key, "没有料可以核销");
        ok(call("prod1", url(mo) + "/supplement", Map.of("itemId", c.supplied, "qty", 10, "reason", "重新领料")));
        ok(complete(mo, body));
    }

    /** 6：放行后又冻结的成品，可以直接判不合格。 */
    @Test
    void frozenFinishedBatchCanBeRejected() throws Exception {
        Case c = newCase(false);
        Batch b = output(ok(complete(order(c, true), done(100, today, List.of(lot(c.sourced, "A", 5))))));
        ok(release(b, "RELEASED"));
        ok(call("qa1", "/api/quality/freeze", Map.of("batchNos", List.of(b.getBatchNo()), "reason", "微生物超标", "password", PWD)));
        refused(release(b, "RELEASED"), "已冻结");
        assertThat(ok(release(b, "REJECTED")).get("status").asText()).isEqualTo("REJECTED");
        assertThat(audits(b.getBatchNo())).contains("冻结成品判不合格");
    }

    /** 7：生产日期早于发料日期要说明，申报时写过的完工登记沿用。 */
    @Test
    void productionDateBeforeIssueNeedsANote() throws Exception {
        Case c = newCase(true);
        long mo = order(c, true);
        var lots = List.of(lot(c.sourced, "A", 5));
        LocalDate d = today.minusDays(3);
        refused(submit(c, mo, report(d, lots)), "早于发料日期");
        ok(submit(c, mo, report(d, lots, "mfgDateNote", "发料单后补")));
        refused(complete(mo, done(100, d.minusDays(1), lots, "diffNote", "日期以批记录为准")), "早于发料日期");
        ok(complete(mo, done(100, d, lots)));
        assertThat(orders.findById(mo).orElseThrow().getMfgDateNote()).isEqualTo("发料单后补");
    }

    /** 8：抬高加工费要另一个人签批；有门户账号的受托厂自己确认对账单。 */
    @Test
    void raisingTheFeeNeedsAnotherPersonAndTheFactoryConfirmsItself() throws Exception {
        Case c = newCase(true);
        long mo = order(c, true);
        ok(release(output(ok(complete(mo, done(100, today, List.of(lot(c.sourced, "A", 5)))))), "RELEASED"));
        String fee = url(mo) + "/processing-fee";
        ok(call("purchase1", fee, Map.of("processingUnitFee", 2, "processingTaxRate", 6)));
        refused(call("purchase1", fee, Map.of("processingUnitFee", 20, "processingTaxRate", 6)), "原因");
        JsonNode asked = ok(call("purchase1", fee, Map.of("processingUnitFee", 20, "processingTaxRate", 6, "reason", "涨价")));
        assertThat(asked.at("/order/processingUnitFee").decimalValue()).isEqualByComparingTo("2");
        String decide = "/api/mfg-orders/fee-changes/" + asked.at("/change/id").asLong() + "/decide";
        refused(call("purchase1", fee, Map.of("processingUnitFee", 3, "processingTaxRate", 6, "reason", "再改")), "待签批");
        refused(call("purchase1", decide, Map.of("approve", true, "password", PWD)), "不能是申请人");
        assertThat(send("sales1", get("/api/mfg-orders/fee-changes")).status()).isEqualTo(403);
        assertThat(send("finance1", get("/api/mfg-orders/fee-changes")).text()).contains("涨价");
        String todos = send("prod1", get("/api/dashboard")).text();
        assertThat(todos).contains("委外加工费改价待签批").doesNotContain("涨价");
        refused(call("finance1", decide, Map.of("approve", false, "password", PWD)), "写明原因");
        ok(call("finance1", decide, Map.of("approve", false, "note", "没有新报价", "password", PWD)));
        refused(call("finance1", decide, Map.of("approve", true, "password", PWD)), "不能重复签批");

        long again = ok(call("purchase1", fee, Map.of("processingUnitFee", 2.5, "processingTaxRate", 6, "reason", "新报价单 Q-2"))).at("/change/id").asLong();
        assertThat(ok(call("finance1", "/api/mfg-orders/fee-changes/" + again + "/decide", Map.of("approve", true, "password", PWD))).get("processingUnitFee").decimalValue())
                .isEqualByComparingTo("2.5");
        // 往下改直接生效，再往上改回去还是要签批
        assertThat(ok(call("purchase1", fee, Map.of("processingUnitFee", 2, "processingTaxRate", 6, "reason", "谈下来了"))).get("change").isNull()).isTrue();
        long back = ok(call("purchase1", fee, Map.of("processingUnitFee", 2.5, "processingTaxRate", 6, "reason", "改回去"))).at("/change/id").asLong();
        ok(call("purchase1", "/api/mfg-orders/fee-changes/" + back + "/decide", Map.of("approve", false, "note", "填错了", "password", PWD)));

        JsonNode st = ok(call("purchase1", "/api/statements", Map.of("supplierId", c.factory, "periodTo", today.toString())));
        String statement = "/api/statements/" + st.get("id").asLong();
        assertThat(st.get("totalAmount").decimalValue()).isEqualByComparingTo("200");
        assertThat(st.get("offlineConfirmAllowed").asBoolean()).isFalse();
        refused(call("purchase1", statement + "/offline-confirm", Map.of("confirmedOn", today.toString(), "reference", "回签", "password", PWD)), "由受托厂在门户确认");
        ok(call(c.portal(), "/api/portal/oem/statements/" + st.get("id").asLong() + "/confirm", Map.of()));
    }

    /** 9：准时率按入库那天算，超期没完工的算不准时，总览标出超期。 */
    @Test
    void overdueOrdersCountAsLate() throws Exception {
        Case c = newCase(false);
        List<Long> ids = new ArrayList<>();
        for (int late : new int[] {0, 10, 10}) {
            ids.add(ok(call("prod1", "/api/mfg-orders", Map.of("factoryId", c.factory, "fgItemId", c.fg, "plannedQty", 100, "plannedDate", today.minusDays(late).toString()))).get("id").asLong());
        }
        for (long id : ids.subList(0, 2)) {
            ok(call("prod1", url(id) + "/issue", Map.of()));
            // 生产日期都在计划日以前，但有一张晚了 10 天才入库
            ok(complete(id, done(100, today.minusDays(12), List.of(lot(c.sourced, "A", 5)), "mfgDateNote", "发料后补")));
        }
        for (JsonNode f : read("prod1", "/api/analytics/kpi").get("factories")) {
            if (f.get("factoryName").asText().equals("受托厂" + c.key)) {
                assertThat(f.get("completed").asInt()).isEqualTo(2);
                assertThat(f.get("onTime").asInt()).isEqualTo(1);
                assertThat(f.get("overdueOpen").asInt()).isEqualTo(1);
                assertThat(f.get("onTimeRate").asDouble()).isEqualTo(33.3);
            }
        }
        String moNo = orders.findById(ids.get(2)).orElseThrow().getMoNo();
        for (JsonNode t : read("prod1", "/api/dashboard").get("todos")) {
            if (moNo.equals(t.get("ref").asText()) && "MO_ISSUE".equals(t.get("kind").asText())) {
                assertThat(t.get("level").asText()).isEqualTo("bad");
                assertThat(t.get("detail").asText()).contains("已超期 10 天");
            }
        }
    }

    /** 10：发料以后生产方审核不合格的，完工和放行都看得到并留记录，不拦。 */
    @Test
    void factoryProblemsAreShownAndRecordedAtRelease() throws Exception {
        Case c = newCase(false);
        long mo = order(c, true);
        assertThat(read("prod1", url(mo)).get("factoryProblems")).isEmpty();
        as("admin", () -> {
            suppliers.audit(c.factory, today, AuditResult.FAIL);
            return null;
        });
        assertThat(read("prod1", url(mo)).get("factoryProblems").toString()).contains("不在合格名录");
        Batch b = output(ok(complete(mo, done(100, today, List.of(lot(c.sourced, "A", 5))))));
        assertThat(read("qso1", "/api/quality/batches/" + b.getId() + "/factory-problems").toString()).contains("不在合格名录");
        ok(release(b, "RELEASED"));
        assertThat(audits(b.getBatchNo())).contains("生产方提醒：受托厂" + c.key);
        for (JsonNode d : read("qso1", "/api/quality/queue").get("recent")) {
            if (d.get("batchId").asLong() == b.getId()) {
                assertThat(d.get("factoryNote").asText()).contains("不在合格名录");
            }
        }
    }

    /** 11：申报只收这张单的代采物料，不透露别的物料；没发料的单子不给看库存。 */
    @Test
    void portalOnlySeesWhatBelongsToTheOrder() throws Exception {
        Case c = newCase(true);
        long planned = order(c, false);
        JsonNode before = read(c.portal(), "/api/portal/oem/orders").at("/0/requirements/0");
        assertThat(before.get("picks")).isEmpty();
        assertThat(before.get("shortQty").isNull()).isTrue();
        assertThat(before.get("requiredQty").decimalValue()).isEqualByComparingTo("10");
        ok(call("prod1", url(planned) + "/issue", Map.of()));
        JsonNode pick = read(c.portal(), "/api/portal/oem/orders").at("/0/requirements/0/picks/0");
        assertThat(pick.get("batchNo").asText()).isEqualTo("LOT-" + c.key);
        assertThat(pick.get("warehouseName").isNull()).isTrue();

        Item other = master.listItems().stream().filter(i -> "RM-NIA-001".equals(i.getCode())).findFirst().orElseThrow();
        for (long wrong : new long[] {other.getId(), c.supplied, c.fg}) {
            Reply r = submit(c, planned, report(today, List.of(lot(c.sourced, "A", 5), lot(wrong, "B", 1))));
            refused(r, "不属于这张单");
            assertThat(r.text()).doesNotContain(other.getName());
        }
    }

    /** 12：停止委托以后，合同也不能提交和签批。 */
    @Test
    void contractCannotBeSignedAfterOutsourcingStopped() throws Exception {
        Case c = newCase(false);
        long id = ok(call("purchase1", "/api/oem-contracts", Map.of("factoryId", c.factory, "title", "委托合同", "extNo", "HT-" + c.key, "signedOn", today.toString(),
                "validFrom", today.toString(), "validTo", today.plusYears(1).toString(), "rmSupply", "MIXED", "pkSupply", "MIXED", "recordKeeper", "BOTH", "productIds", List.of(c.fg)))).get("id").asLong();
        plm.attach(OwnerType.OEM_CONTRACT, id);
        ok(call("purchase1", "/api/oem-contracts/" + id + "/submit", Map.of()));
        long change = ok(call("qa1", "/api/oem-changes", Map.of("factoryId", c.factory, "types", List.of(com.cosmetic.scm.domain.OemChangeType.values()[0].name()),
                "source", com.cosmetic.scm.domain.OemChangeSource.values()[0].name(), "foundOn", today.toString(), "description", "关键设备停用"))).get("id").asLong();
        ok(call("qso1", "/api/oem-changes/" + change + "/assess", Map.of("result", "STOPPED", "opinion", "不再满足", "ordersPlan", "无", "replacement", "换厂", "password", PWD)));
        refused(call("qso1", "/api/oem-contracts/" + id + "/approve", Map.of("checked", List.copyOf(com.cosmetic.scm.oemcontract.OemContractService.CLAUSES.keySet()), "password", PWD)),
                "已停止委托", "签批委托生产合同");
        ok(call("qso1", "/api/oem-contracts/" + id + "/reject", Map.of("note", "已停止委托")));
        refused(call("purchase1", "/api/oem-contracts/" + id + "/submit", Map.of()), "已停止委托");
        assertThat(orders.findByFactoryIdAndMoTypeOrderByIdDesc(c.factory, com.cosmetic.scm.domain.MoType.OEM)).noneMatch(m -> m.getStatus() == MoStatus.ISSUED);
    }
}
