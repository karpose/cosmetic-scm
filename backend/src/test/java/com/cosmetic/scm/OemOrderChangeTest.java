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
import com.cosmetic.scm.inventory.BatchGenealogy;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.GenealogyRepository;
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

/** 委托单的审批、变更留版本、受托厂接单和异议、打印，以及一张单分几批完工。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-oem-orders;MODE=MySQL;DB_CLOSE_DELAY=-1")
class OemOrderChangeTest {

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
    @Autowired GenealogyRepository genealogy;
    @Autowired UserRepository users;
    @Autowired UserService userService;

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

    private Reply create(Case c, int qty) throws Exception {
        return call("prod1", "/api/mfg-orders", Map.of("factoryId", c.factory, "fgItemId", c.fg, "plannedQty", qty, "plannedDate", today.plusDays(10).toString()));
    }

    /** 每瓶用供料 0.1 kg、代采 0.05 kg。 */
    private long order(Case c, int qty) throws Exception {
        long id = ok(create(c, qty)).get("id").asLong();
        ok(call("prod1", url(id) + "/issue", Map.of()));
        return id;
    }

    private Reply change(String user, long mo, int qty, int days) throws Exception {
        return call(user, url(mo) + "/changes", Map.of("plannedQty", qty, "plannedDate", today.plusDays(days).toString(), "reason", "渠道加单，内部原因"));
    }

    private static Map<String, Object> decide(boolean approve, String note) {
        return note == null ? Map.of("approve", approve, "password", PWD) : Map.of("approve", approve, "note", note, "password", PWD);
    }

    private JsonNode portalOrder(Case c, long mo) throws Exception {
        for (JsonNode o : read(c.portal(), "/api/portal/oem/orders")) {
            if (o.get("id").asLong() == mo) {
                return o;
            }
        }
        return null;
    }

    private Reply reply(Case c, long mo, String reply, String note) throws Exception {
        return call(c.portal(), "/api/portal/oem/orders/" + mo + "/reply", with(Map.of("reply", reply), "note", note));
    }

    private void approveLine(Integer qty) throws Exception {
        ok(call("admin", "/api/purchase-rules/oem-approval", with(Map.of("reason", "测试", "password", ADMIN_PWD), "approveQty", qty)));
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

    /** 达到审批线的委托单，另一个人批准以前受托厂看不到，不能发料、打印。 */
    @Test
    void largeOrdersNeedASecondPerson() throws Exception {
        Case c = newCase(true);
        assertThat(ok(create(c, 5000)).get("approvalStatus").asText()).as("默认不审批").isEqualTo("NONE");
        assertThat(call("prod1", "/api/purchase-rules/oem-approval", Map.of("reason", "x", "password", PWD)).status()).isEqualTo(403);
        approveLine(1000);
        try {
            assertThat(ok(create(c, 999)).get("approvalStatus").asText()).isEqualTo("NONE");
            JsonNode mo = ok(create(c, 1000));
            long id = mo.get("id").asLong();
            assertThat(mo.get("approvalStatus").asText()).isEqualTo("PENDING");
            assertThat(portalOrder(c, id)).isNull();
            assertThat(send(c.portal(), get("/api/portal/oem/orders/" + id + "/attachments")).status()).isEqualTo(404);
            assertThat(reply(c, id, "CONFIRMED", null).status()).isEqualTo(404);
            refused(call("prod1", url(id) + "/issue", Map.of()), "还没有审批");
            refused(send("prod1", get(url(id) + "/print")), "还没审批");
            assertThat(read("prod1", "/api/mfg-orders/approvals").findValuesAsText("id")).contains(String.valueOf(id));
            assertThat(read("prod1", url(id) + "/readiness").toString()).contains("还没有审批");
            assertThat(read("prod1", "/api/dashboard").toString()).contains("MO_APPROVAL");
            refused(call("prod1", url(id) + "/approval", decide(true, null)), "审批人不能是下单人");
            assertThat(call("purchase1", url(id) + "/approval", decide(true, null)).status()).isEqualTo(403);

            // 审批前改的直接生效，不算新的一版；改的人也不能批
            JsonNode edited = ok(change("admin", id, 1200, 12));
            assertThat(edited.get("applied").asBoolean()).isTrue();
            assertThat(edited.get("order").get("revisionNo").asInt()).isEqualTo(1);
            refused(call("admin", url(id) + "/approval", with(decide(true, null), "password", ADMIN_PWD)), "改过这张单的人");
            as("admin", () -> userService.newUser("prod2-oem", "生产二", PWD, EnumSet.of(Role.PRODUCTION), null, false));
            assertThat(ok(call("prod2-oem", url(id) + "/approval", decide(true, null))).get("approvalStatus").asText()).isEqualTo("APPROVED");
            refused(call("prod2-oem", url(id) + "/approval", decide(true, null)), "已审批");
            assertThat(portalOrder(c, id).get("plannedQty").decimalValue()).isEqualByComparingTo("1200");

            long rejected = ok(create(c, 2000)).get("id").asLong();
            refused(call("prod2-oem", url(rejected) + "/approval", decide(false, null)), "写明原因");
            JsonNode back = ok(call("prod2-oem", url(rejected) + "/approval", decide(false, "量太大")));
            assertThat(back.get("status").asText()).isEqualTo("CANCELLED");
            assertThat(back.get("cancelReason").asText()).isEqualTo("审批退回：量太大");
            assertThat(portalOrder(c, rejected)).isNull();

            // 已经批准的单子再加量，要另一个人批准才生效；减量、只改日期直接生效
            JsonNode asked = ok(change("prod1", id, 1500, 12));
            assertThat(asked.get("applied").asBoolean()).isFalse();
            assertThat(asked.get("order").get("plannedQty").decimalValue()).isEqualByComparingTo("1200");
            assertThat(asked.get("order").get("changePending").asBoolean()).isTrue();
            refused(change("prod1", id, 1600, 12), "待审批的变更");
            long pending = read("prod1", "/api/mfg-orders/changes").get(0).get("id").asLong();
            refused(call("prod1", "/api/mfg-orders/changes/" + pending + "/decide", decide(true, null)), "审批人不能是申请人");
            JsonNode applied = ok(call("prod2-oem", "/api/mfg-orders/changes/" + pending + "/decide", decide(true, null)));
            assertThat(applied.get("plannedQty").decimalValue()).isEqualByComparingTo("1500");
            assertThat(applied.get("revisionNo").asInt()).isEqualTo(2);
            assertThat(ok(change("prod1", id, 1400, 12)).get("applied").asBoolean()).isTrue();
            ok(change("prod1", id, 1450, 12));
            pending = read("prod1", "/api/mfg-orders/changes").get(0).get("id").asLong();
            ok(call("prod1", "/api/mfg-orders/changes/" + pending + "/decide", decide(false, "不加了")));
            assertThat(audits("撤回生产单变更")).contains("不加了");
        } finally {
            approveLine(null);
        }
    }

    /** 每次变更都是新的一版，受托厂重新确认；有异议没处理的不能发料。受托厂看不到内部写的变更原因。 */
    @Test
    void factoryConfirmsOrDisputesEachRevision() throws Exception {
        Case c = newCase(true);
        Case other = newCase(true);
        long id = ok(create(c, 100)).get("id").asLong();
        assertThat(portalOrder(c, id).get("replyState").asText()).isEqualTo("WAITING");
        assertThat(reply(other, id, "CONFIRMED", null).status()).as("别家的单子").isEqualTo(404);
        refused(reply(c, id, "DISPUTED", " "), "写清");
        assertThat(ok(reply(c, id, "DISPUTED", "交期来不及")).get("replyState").asText()).isEqualTo("DISPUTED");
        refused(call("prod1", url(id) + "/issue", Map.of()), "提出了异议", "交期来不及");
        assertThat(read("prod1", "/api/dashboard").toString()).contains("MO_FACTORY_DISPUTE");
        assertThat(read("prod1", url(id) + "/readiness").toString()).contains("交期来不及");
        ok(call("prod1", url(id) + "/factory-replies/answer", Map.of("note", "可以晚两天")));
        assertThat(portalOrder(c, id).get("replies").get(0).get("handledNote").asText()).isEqualTo("可以晚两天");

        refused(change("prod1", id, 100, 10), "没有变化");
        refused(change("prod1", id, 100, -1), "不能早于今天");
        assertThat(ok(change("prod1", id, 100, 15)).get("order").get("revisionNo").asInt()).isEqualTo(2);
        Reply mine = send(c.portal(), get("/api/portal/oem/orders"));
        assertThat(mine.text()).contains("计划日期 ").doesNotContain("内部原因");
        assertThat(portalOrder(c, id).get("replyState").asText()).isEqualTo("WAITING");
        assertThat(ok(reply(c, id, "CONFIRMED", null)).get("stage").asText()).isEqualTo("CONFIRMED");
        refused(reply(c, id, "CONFIRMED", null), "已经确认过了");
        ok(call("prod1", url(id) + "/issue", Map.of()));

        // 发料以后加量：按新数量补发差的部分，受托厂照新的一版确认
        refused(call("prod1", url(id) + "/top-up", Map.of()), "不用补发");
        ok(change("prod1", id, 160, 15));
        JsonNode more = ok(call("prod1", url(id) + "/top-up", Map.of()));
        assertThat(onHand(supplied(c), c.consignment)).isEqualByComparingTo("16");
        assertThat(more.toString()).contains("加量补发", "计划数量改为 160");
        // 不用门户的登记线下确认
        ok(call("prod1", url(id) + "/factory-replies", Map.of("reply", "CONFIRMED", "factoryPerson", "王工", "note", "邮件回签")));
        assertThat(portalOrder(c, id).get("replyState").asText()).isEqualTo("CONFIRMED");
        assertThat(read("prod1", url(id) + "/changes")).hasSize(2);

        JsonNode print = read("prod1", url(id) + "/print");
        assertThat(print.get("revisionNo").asInt()).isEqualTo(3);
        assertThat(print.get("materials")).hasSize(2);
        assertThat(read("sales1", url(id) + "/print").get("materials")).isEmpty();
        // 受托厂申报以后、确认入库以前不能改数量
        ok(submit(c, id, report(today, List.of(lot(c.sourced, "S1", 8)), "actualQty", 160)));
        refused(change("prod1", id, 170, 15), "已经申报完工");
    }

    /** 一张委托单分两批完工：每批各自的批号、用料谱系、放行、加工费、到仓运输；中间单子还是已发料。 */
    @Test
    void oneOrderCanFinishInSeveralBatches() throws Exception {
        Case c = newCase(true);
        long id = order(c, 200);
        ok(call("purchase1", url(id) + "/processing-fee", Map.of("processingUnitFee", 2, "processingTaxRate", 13)));
        Batch raw = supplied(c);
        List<Map<String, Object>> eight = List.of(Map.of("batchId", raw.getId(), "qty", 8));

        refused(submit(c, id, report(today, List.of(lot(c.sourced, "S1", 4)), "actualQty", 80, "moreBatches", true, "leftovers", eight)), "不登记余料");
        refused(submit(c, id, report(today, List.of(lot(c.sourced, "S1", 4)), "actualQty", 80, "moreBatches", true, "used", List.of(Map.of("batchId", raw.getId(), "qty", 21)))), "只发了 20");
        refused(submit(c, id, report(today, List.of(lot(c.sourced, "S1", 4)), "actualQty", 80)), "95%–102%");
        ok(submit(c, id, report(today, List.of(lot(c.sourced, "S1", 4)), "actualQty", 80, "moreBatches", true, "used", eight)));
        refused(complete(id, done(80, today, List.of(lot(c.sourced, "S1", 4)), "moreBatches", true, "diffNote", "漏填")), "请填写这一批用了多少");
        refused(complete(id, done(80, today, List.of(lot(c.sourced, "S1", 4)), "moreBatches", true, "used", List.of(Map.of("batchId", raw.getId(), "qty", 7.9)))), "本批用料申报");
        JsonNode first = ok(complete(id, done(80, today, List.of(lot(c.sourced, "S1", 4)), "moreBatches", true, "used", eight, "receivedQty", 78, "receivedNote", "受托厂留样 2")));
        assertThat(first.get("status").asText()).isEqualTo("ISSUED");
        assertThat(first.get("outputs")).hasSize(1);
        Batch one = output(first);
        assertThat(onHand(raw, c.consignment)).isEqualByComparingTo("12");
        assertThat(genealogy.findByChildBatchId(one.getId())).filteredOn(g -> g.getSupplyMode() == SupplyMode.BRAND).extracting(BatchGenealogy::getQty)
                .singleElement().satisfies(q -> assertThat(q).isEqualByComparingTo("8"));
        JsonNode detail = read("prod1", url(id));
        assertThat(detail.get("requirements").findValue("usedQty").decimalValue()).isEqualByComparingTo("8");
        refused(call("prod1", url(id) + "/cancel", Map.of("reason", "不要了")), "不能取消");
        refused(call("qso1", url(id) + "/scrap", Map.of("reason", "全废", "password", PWD)), "不能整批报废");
        refused(change("prod1", id, 70, 10), "已经完工 80");

        // 第一批先放行、先结算加工费，不用等整张单
        ok(release(one, "RELEASED"));
        String preview = "/api/statements/preview?supplierId=" + c.factory + "&periodTo=" + today;
        assertThat(read("purchase1", preview).get("lines")).hasSize(1);
        ok(call("purchase1", "/api/statements", Map.of("supplierId", c.factory, "periodTo", today.toString())));
        assertThat(read("purchase1", preview).get("lines")).isEmpty();

        ok(submit(c, id, report(today, List.of(lot(c.sourced, "S2", 6)), "actualQty", 118, "extBatchNo", "F-2")));
        JsonNode second = ok(complete(id, done(118, today, List.of(lot(c.sourced, "S2", 6)), "extBatchNo", "F-2")));
        assertThat(second.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(second.get("actualQty").decimalValue()).isEqualByComparingTo("198");
        assertThat(second.get("yieldPct").decimalValue()).isEqualByComparingTo("99");
        assertThat(second.get("outputs")).hasSize(2);
        Batch two = batches.findByBatchNo(second.get("outputs").get(1).get("batchNo").asText()).orElseThrow();
        assertThat(genealogy.findByChildBatchId(two.getId())).filteredOn(g -> g.getSupplyMode() == SupplyMode.BRAND).extracting(BatchGenealogy::getQty)
                .singleElement().satisfies(q -> assertThat(q).isEqualByComparingTo("12"));
        assertThat(onHand(raw, c.consignment)).isEqualByComparingTo("0");
        ok(release(two, "RELEASED"));
        JsonNode lines = read("purchase1", preview).get("lines");
        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).get("batchNo").asText()).isEqualTo(two.getBatchNo());

        // 物料批次追到两个成品批次；代采批号只追到用它的那一批
        assertThat(read("qa1", "/api/trace/" + raw.getBatchNo()).toString()).contains(one.getBatchNo(), two.getBatchNo());
        assertThat(genealogy.findByChildBatchId(two.getId())).extracting(BatchGenealogy::getExtBatchNo).contains("S2").doesNotContain("S1");
        // 用料合计等于理论，不算超耗；成本、年度质量回顾、到仓运输都一批一行
        String moNo = second.get("moNo").asText();
        assertThat(read("purchase1", "/api/analytics/batch-costs").findValuesAsText("outBatchNo")).contains(one.getBatchNo(), two.getBatchNo());
        assertThat(read("qa1", "/api/analytics/pqr?fgItemId=" + c.fg).get("batches")).hasSize(2);
        assertThat(read("prod1", "/api/transport/candidates?direction=INBOUND").findValuesAsText("docNo")).contains(moNo, moNo + " 第 2 批");
    }

    /** 剩下的不做了：结束委托单，没用完的料留在寄存仓给下一张单。 */
    @Test
    void remainingQuantityCanBeDropped() throws Exception {
        Case c = newCase(false);
        long id = order(c, 200);
        Batch raw = supplied(c);
        refused(call("prod1", url(id) + "/finish", Map.of("note", "不做了")), "整批报废");
        refused(complete(id, done(80, today, List.of(lot(c.sourced, "S1", 4)), "moreBatches", true, "used", List.of(Map.of("batchId", raw.getId(), "qty", 5)))), "95%");
        ok(complete(id, done(80, today, List.of(lot(c.sourced, "S1", 4)), "moreBatches", true, "used", List.of(Map.of("batchId", raw.getId(), "qty", 8)))));
        JsonNode closed = ok(call("prod1", url(id) + "/finish", Map.of("note", "渠道减单，剩下的不做"))).get("mo");
        assertThat(closed.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(closed.get("finishNote").asText()).isEqualTo("渠道减单，剩下的不做");
        assertThat(onHand(raw, c.consignment)).isEqualByComparingTo("12");
        // 下一张单先用这 12 kg
        order(c, 100);
        assertThat(onHand(raw, main)).isEqualByComparingTo("480");
        assertThat(audits("结束委托单")).contains("剩下的不再生产");
    }

    /** 自产工单按整张单填批记录，不能分批完工；发料后也不能改数量。 */
    @Test
    void inHouseOrdersKeepOneBatch() throws Exception {
        Case c = newCase(false);
        long own = as("admin", () -> master.createPartner(new MasterDtos.PartnerReq("OWN-" + c.key, "自有工厂" + c.key, PartnerKind.OWN_FACTORY, "LIC-O" + c.key, today.plusYears(2), "护肤类", c.key,
                null, 0, null, null, true, true))).id();
        long id = ok(call("prod1", "/api/mfg-orders", Map.of("factoryId", own, "fgItemId", c.fg, "plannedQty", 50, "plannedDate", today.plusDays(5).toString()))).get("id").asLong();
        assertThat(ok(change("prod1", id, 60, 5)).get("order").get("plannedQty").decimalValue()).isEqualByComparingTo("60");
        String token = "Bearer " + tokens.get("prod1");
        assertThat(mvc.perform(get("/api/reports/mo-changes").header("Authorization", token)).andReturn().getResponse().getStatus()).isEqualTo(200);
        refused(send("prod1", get(url(id) + "/print")), "自产工单");
        refused(call("prod1", url(id) + "/factory-replies", Map.of("reply", "CONFIRMED", "factoryPerson", "x", "note", "x")), "自产工单");
    }
}
