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

/** 委托生产的不合格成品：返工、退回受托厂、加工费冲减和扣款，以及加工费协议价。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-oem-ncr;MODE=MySQL;DB_CLOSE_DELAY=-1")
class OemNonconformingTest {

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

    private static String url(long mo) {
        return "/api/mfg-orders/" + mo;
    }

    private static Map<String, Object> lot(long item, String no, Object qty) {
        return Map.of("itemId", item, "extBatchNo", no, "qty", qty);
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

    private BigDecimal onHand(Batch b, long warehouse) {
        return stocks.findByBatchId(b.getId()).stream().filter(s -> s.getWarehouseId() == warehouse).map(Stock::getQty).findFirst().orElse(BigDecimal.ZERO);
    }

    private String audits(String text) throws Exception {
        return send("qso1", get("/api/audit").param("q", text)).text();
    }

    /** 完工一批并放行（或判不合格），返回批次。 */
    private Batch make(Case c, int qty, String decision) throws Exception {
        long mo = order(c, qty);
        Batch b = output(ok(complete(mo, done(qty, today, List.of(lot(c.sourced, "S-1", new BigDecimal(qty).multiply(new BigDecimal("0.05"))))))));
        ok(release(b, decision));
        return batches.findById(b.getId()).orElseThrow();
    }

    /** 放行过的批次后来发现问题：冻结，再判不合格。 */
    private void reject(Batch b) throws Exception {
        ok(call("qa1", "/api/quality/freeze", Map.of("batchNos", List.of(b.getBatchNo()), "reason", "泵头漏液", "password", PWD)));
        ok(release(b, "REJECTED"));
    }

    private int export(String user, String key) throws Exception {
        read(user, "/api/dashboard");
        return mvc.perform(get("/api/reports/" + key).header("Authorization", "Bearer " + tokens.get(user))).andReturn().getResponse().getStatus();
    }

    private Reply rework(String user, Batch b, Object qty) throws Exception {
        return call(user, "/api/mfg-orders/reworks", Map.of("batchId", b.getId(), "qty", qty, "reason", "泵头漏液，供应商换过模具", "assessment", "内容物合格，只换泵头，不影响安全",
                "plan", "拆泵头，换新批次，重新检漏", "docNo", "RW-001"));
    }

    private JsonNode approved(JsonNode mo) throws Exception {
        return ok(call("qa1", url(mo.get("id").asLong()) + "/rework-approval", decide(true, null)));
    }

    /** 下返工单、批准、发料、完工，返回返工后的批次。 */
    private Batch reworked(Batch b, int qty, int good) throws Exception {
        long id = approved(ok(rework("prod1", b, qty))).get("id").asLong();
        ok(call("prod1", url(id) + "/issue", Map.of()));
        return output(ok(complete(id, done(good, today, List.of(), "extBatchNo", "F-R", "balanceNote", "检漏损耗"))));
    }

    private Reply returnToFactory(Batch b, Object qty, String handling) throws Exception {
        return call("purchase1", "/api/supplier-returns", with(Map.of("batchId", b.getId(), "warehouseId", main, "qty", qty, "reason", "漏液"), "handling", handling));
    }

    /** 退回并签批发货。 */
    private long returned(Batch b, Object qty, String handling) throws Exception {
        long id = ok(returnToFactory(b, qty, handling)).get("id").asLong();
        ok(call("qa1", "/api/supplier-returns/" + id + "/approve", Map.of("password", PWD)));
        ok(call("purchase1", "/api/supplier-returns/" + id + "/ship", Map.of("carrier", "德邦", "trackingNo", "DB-1")));
        return id;
    }

    private void agree(Case c, String price) throws Exception {
        ok(call("purchase1", "/api/supplier-prices", Map.of("supplierId", c.factory, "itemId", c.fg, "unitPrice", new BigDecimal(price), "taxRate", 6, "validFrom", today.toString())));
    }

    private JsonNode preview(Case c) throws Exception {
        return read("purchase1", "/api/statements/preview?supplierId=" + c.factory + "&periodTo=" + today);
    }

    private Reply statement(Case c) throws Exception {
        return call("purchase1", "/api/statements", Map.of("supplierId", c.factory, "periodTo", today.toString(), "allowNegative", true));
    }

    private Reply charge(Case c, Batch b, String kind, String amount) throws Exception {
        long mo = read("purchase1", "/api/mfg-orders").findParents("moNo").stream().filter(m -> b.getSourceNo().equals(m.get("moNo").asText())).findFirst().orElseThrow().get("id").asLong();
        return call("purchase1", "/api/oem-charges", with(Map.of("factoryId", c.factory, "moId", mo, "kind", kind, "amount", new BigDecimal(amount), "reason", "漏液批次"), "batchId", b.getId()));
    }

    /** 返工：只有判了不合格的委托批次能下，质量部门批准后受托厂才看得到，返工后的批次沿用原来的生产日期和有效期，重新放行。 */
    @Test
    void reworkNeedsQualityApprovalAndKeepsTheOriginalDates() throws Exception {
        Case c = newCase(true);
        Batch b = make(c, 100, "RELEASED");
        refused(rework("prod1", b, 50), "判定不合格以后才能返工");
        reject(b);
        String board = read("qa1", "/api/quality/ncr-dispositions").toString();
        assertThat(board).contains(b.getBatchNo()).contains("退回受托厂、返工或报废清零");
        BigDecimal stock = onHand(b, main);
        refused(rework("prod1", b, stock.add(BigDecimal.ONE)), "还能返工 " + stock.stripTrailingZeros().toPlainString());
        assertThat(rework("purchase1", b, 10).status()).isEqualTo(403);

        JsonNode mo = ok(rework("qa1", b, 90));
        long id = mo.get("id").asLong();
        assertThat(mo.get("approvalStatus").asText()).isEqualTo("PENDING");
        assertThat(mo.get("rework").get("batchNo").asText()).isEqualTo(b.getBatchNo());
        assertThat(portalOrder(c, id)).isNull();
        refused(call("prod1", url(id) + "/issue", Map.of()), "还没有审批");
        refused(rework("prod1", b, 90), "还能返工");
        refused(returnToFactory(b, 20, "DESTROY"), "已经下了返工单");
        assertThat(read("qa1", "/api/dashboard").toString()).contains("MO_REWORK_APPROVAL");
        assertThat(read("qa1", "/api/mfg-orders/reworks/pending").size()).isEqualTo(1);
        assertThat(call("prod1", url(id) + "/approval", decide(true, null)).status()).isEqualTo(400);
        refused(call("qa1", url(id) + "/rework-approval", decide(true, null)), "不能是下单人");
        assertThat(call("prod1", url(id) + "/rework-approval", decide(true, null)).status()).isEqualTo(403);
        assertThat(ok(call("qso1", url(id) + "/rework-approval", decide(true, null))).get("approvalStatus").asText()).isEqualTo("APPROVED");
        JsonNode seen = portalOrder(c, id);
        assertThat(seen.get("rework").get("plan").asText()).contains("换新批次");
        assertThat(seen.toString()).doesNotContain("不影响安全");
        refused(call("prod1", url(id) + "/changes", Map.of("plannedQty", 95, "plannedDate", today.plusDays(5).toString(), "reason", "加量")), "返工");

        ok(call("prod1", url(id) + "/issue", Map.of()));
        assertThat(onHand(b, c.consignment)).isEqualByComparingTo("90");
        // 换泵头用的料按需补发，没有标准用量
        ok(call("prod1", url(id) + "/supplement", Map.of("itemId", c.supplied, "qty", 1, "reason", "换料")));
        Batch out = output(ok(complete(id, done(88, today, List.of(), "extBatchNo", "F-R", "balanceNote", "检漏损耗 2 瓶"))));
        assertThat(out.getMfgDate()).isEqualTo(b.getMfgDate());
        assertThat(out.getExpDate()).isEqualTo(b.getExpDate());
        assertThat(onHand(b, c.consignment)).isZero();
        assertThat(read("prod1", url(id)).get("mo").get("outputs").get(0).get("reworkDate").asText()).isEqualTo(today.toString());
        assertThat(genealogy.findByChildBatchId(out.getId())).extracting(BatchGenealogy::getParentBatchId).contains(b.getId());
        assertThat(read("prod1", "/api/mfg-orders/material-variance").toString()).doesNotContain(mo.get("moNo").asText());

        ok(release(out, "RELEASED"));
        String up = read("qa1", "/api/trace/" + out.getBatchNo()).toString();
        assertThat(up).contains(b.getBatchNo()).contains("LOT-" + c.key);
        assertThat(read("qa1", "/api/trace/LOT-" + c.key).toString()).contains(out.getBatchNo());
        assertThat(export("prod1", "rework-orders")).isEqualTo(200);
        assertThat(read("prod1", url(id) + "/print").get("rework").get("docNo").asText()).isEqualTo("RW-001");
    }

    /** 退回的返工单作废；原批次重大偏差没关，返工后的批次也不能放行。 */
    @Test
    void rejectedReworkIsVoidAndTheCauseMustBeClosedBeforeRelease() throws Exception {
        Case c = newCase(false);
        Batch b = make(c, 100, "REJECTED");
        JsonNode mo = ok(rework("prod1", b, 50));
        refused(call("qa1", url(mo.get("id").asLong()) + "/rework-approval", decide(false, null)), "写明原因");
        JsonNode back = ok(call("qa1", url(mo.get("id").asLong()) + "/rework-approval", decide(false, "没有返工验证")));
        assertThat(back.get("status").asText()).isEqualTo("CANCELLED");
        assertThat(back.get("cancelReason").asText()).contains("没有返工验证");

        Batch out = reworked(b, 100, 99);
        long dev = ok(call("qa1", "/api/qms/deviations", Map.of("occurredDate", today.toString(), "area", "PRODUCTION", "level", "MAJOR", "batchNo", b.getBatchNo(),
                "title", "泵头漏液", "description", "漏液", "dueDate", today.plusDays(10).toString()))).get("id").asLong();
        refused(release(out, "RELEASED"), "偏差");
        ok(call("qa1", "/api/qms/deviations/" + dev + "/investigate", Map.of("rootCause", "模具磨损")));
        long capa = ok(call("qa1", "/api/qms/capas", Map.of("sourceType", "DEVIATION", "deviationId", dev, "actionType", "CORRECTIVE", "description", "换模具", "owner", "受托厂", "dueDate", today.plusDays(10).toString()))).get("id").asLong();
        ok(call("qa1", "/api/qms/capas/" + capa + "/done", Map.of("note", "已换")));
        ok(call("qso1", "/api/qms/capas/" + capa + "/verify", Map.of("effective", true, "note", "检漏合格", "password", PWD)));
        ok(call("qso1", "/api/qms/deviations/" + dev + "/close", Map.of("conclusion", "可以返工", "password", PWD)));
        ok(release(out, "RELEASED"));
    }

    /** 退回受托厂：选怎么处理，质量签批后扣库存，受托厂在门户签收，销毁的要传证明。没结算过加工费的不冲减。 */
    @Test
    void rejectedProductGoesBackToTheFactory() throws Exception {
        Case c = newCase(true);
        Case other = newCase(true);
        agree(c, "5");
        Batch good = make(c, 50, "RELEASED");
        refused(returnToFactory(good, 10, "DESTROY"), "判定不合格以后才能退回受托厂");
        Batch b = make(c, 100, "REJECTED");
        refused(returnToFactory(b, 10, null), "销毁还是另行处理");
        assertThat(read("purchase1", "/api/supplier-returns/candidates?supplierId=" + c.factory).findValuesAsText("batchNo")).containsExactly(b.getBatchNo());
        long id = returned(b, 100, "DESTROY");
        assertThat(onHand(b, main)).isZero();
        assertThat(read(c.portal(), "/api/portal/oem/returns").findValuesAsText("batchNo")).containsExactly(b.getBatchNo());
        assertThat(read(other.portal(), "/api/portal/oem/returns").size()).isZero();
        assertThat(call(other.portal(), "/api/portal/oem/returns/" + id + "/confirm", Map.of()).status()).isEqualTo(404);
        ok(call(c.portal(), "/api/portal/oem/returns/" + id + "/confirm", Map.of("note", "收到 100 瓶")));
        assertThat(read("qa1", "/api/dashboard").toString()).contains("SUPPLIER_RETURN_PROOF");
        ok(send("qa1", org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/attachments")
                .file(new org.springframework.mock.web.MockMultipartFile("file", "销毁证明.pdf", "application/pdf", "%PDF-1.4 x".getBytes(StandardCharsets.UTF_8)))
                .param("ownerType", "SUPPLIER_RETURN").param("ownerId", String.valueOf(id))));
        assertThat(read("qa1", "/api/dashboard").toString()).doesNotContain("SUPPLIER_RETURN_PROOF");
        JsonNode p = preview(c);
        assertThat(p.get("lines")).as("只结算放行的那批，不合格的没付过也不冲减").hasSize(1);
        assertThat(p.get("goodsAmount").decimalValue()).isEqualByComparingTo("250");
    }

    /** 同一批货的加工费只付一次：返工合格的不再结算，结算后退回的按结算价冲减，和加工费扣款合计不超过结算过的。 */
    @Test
    void feeIsPaidOnceAcrossReworkReturnAndCharges() throws Exception {
        Case c = newCase(true);
        agree(c, "5");
        Batch b = make(c, 100, "RELEASED");
        long st = ok(statement(c)).get("id").asLong();
        reject(b);
        BigDecimal stock = onHand(b, main);
        Batch out = reworked(b, 60, 60);
        ok(release(out, "RELEASED"));
        JsonNode p = preview(c);
        assertThat(p.get("lines")).isEmpty();
        assertThat(p.get("reworked").findValuesAsText("batchNo")).containsExactly(out.getBatchNo());

        returned(b, stock.subtract(new BigDecimal("60")), "OTHER");
        reject(out);
        returned(out, 20, "OTHER");
        BigDecimal credit = stock.subtract(new BigDecimal("40")).multiply(new BigDecimal("5")).negate();
        assertThat(preview(c).get("goodsAmount").decimalValue()).isEqualByComparingTo(credit);
        // 退货先冲减，剩下的才能再扣
        refused(charge(c, b, "FEE", "500.01"), "还能冲减 500");
        ok(charge(c, b, "FEE", "200"));
        BigDecimal left = new BigDecimal("300").negate().max(credit);
        assertThat(preview(c).get("goodsAmount").decimalValue()).as("没确认的扣款也占额度").isEqualByComparingTo(left);

        refused(call("purchase1", "/api/statements/" + st + "/cancel", Map.of("reason", " ")), "作废原因");
        ok(call("purchase1", "/api/statements/" + st + "/cancel", Map.of("reason", "重算")));
        assertThat(preview(c).get("lines")).as("原来那张作废了：不合格的都不结算，也没有可冲减的").isEmpty();
    }

    /** 扣款：受托厂确认或提异议，确认后在下一张对账单里扣，作废对账单放回；整批报废的没有批次也能扣。 */
    @Test
    void confirmedChargesAreDeductedFromTheNextStatement() throws Exception {
        Case c = newCase(true);
        Case other = newCase(true);
        agree(c, "5");
        Batch b = make(c, 100, "RELEASED");
        refused(charge(c, b, "FEE", "10"), "还没结算过加工费");
        assertThat(send("qa1", get("/api/oem-charges")).status()).isEqualTo(403);
        long id = ok(charge(c, b, "MATERIAL", "80")).get("id").asLong();
        assertThat(read("purchase1", "/api/oem-charges/basis?moId=" + read("purchase1", "/api/oem-charges").get(0).get("moId").asLong()).get("materialCost").decimalValue())
                .as("供料 10 kg × 100").isEqualByComparingTo("1000");
        assertThat(preview(c).get("lines")).as("没确认的不扣").hasSize(1);
        assertThat(call(other.portal(), "/api/portal/oem/charges/" + id + "/confirm", Map.of()).status()).isEqualTo(404);
        refused(call("purchase1", "/api/oem-charges/" + id + "/offline-confirm", Map.of("confirmedOn", today.toString(), "reference", "函-1", "password", PWD)), "在门户确认");
        ok(call(c.portal(), "/api/portal/oem/charges/" + id + "/dispute", Map.of("note", "应该是 60")));
        assertThat(read("purchase1", "/api/dashboard").toString()).contains("OEM_CHARGE_DISPUTE").doesNotContain("80.00");
        JsonNode mine = read(c.portal(), "/api/portal/oem/charges").get(0);
        assertThat(mine.get("disputeNote").asText()).isEqualTo("应该是 60");
        assertThat(mine.get("createdBy").isNull()).isTrue();
        ok(call("purchase1", "/api/oem-charges/" + id + "/cancel", Map.of("reason", "按 60 重登")));
        id = ok(charge(c, b, "MATERIAL", "60")).get("id").asLong();
        ok(call(c.portal(), "/api/portal/oem/charges/" + id + "/confirm", Map.of()));
        refused(call("purchase1", "/api/oem-charges/" + id + "/cancel", Map.of("reason", "不扣了", "password", PWD)), "登记人不能自己作废");

        JsonNode st = ok(statement(c));
        assertThat(st.get("totalAmount").decimalValue()).isEqualByComparingTo("440");
        assertThat(st.get("lines").get(1).get("chargeLabel").asText()).isEqualTo("物料损失");
        refused(call("finance1", "/api/oem-charges/" + id + "/cancel", Map.of("reason", "不扣了", "password", PWD)), "先作废对账单");
        ok(call("purchase1", "/api/statements/" + st.get("id").asLong() + "/cancel", Map.of("reason", "重算")));
        ok(call("finance1", "/api/oem-charges/" + id + "/cancel", Map.of("reason", "不扣了", "password", PWD)));
        assertThat(ok(statement(c)).get("totalAmount").decimalValue()).isEqualByComparingTo("500");
        ok(charge(c, b, "FEE", "100"));

        // 整批报废的没有成品批次
        long mo = order(c, 40);
        ok(call("qa1", url(mo) + "/scrap", Map.of("reason", "乳化失败", "password", PWD)));
        JsonNode lost = ok(call("purchase1", "/api/oem-charges", Map.of("factoryId", c.factory, "moId", mo, "kind", "MATERIAL", "amount", 400, "taxRate", 0, "reason", "整批报废")));
        ok(call(c.portal(), "/api/portal/oem/charges/" + lost.get("id").asLong() + "/confirm", Map.of()));
        JsonNode red = ok(statement(c));
        assertThat(red.get("totalAmount").decimalValue()).isEqualByComparingTo("-400");
        assertThat(red.get("lines").get(0).get("batchNo").isNull()).isTrue();
        assertThat(read(c.portal(), "/api/portal/oem/statements").toString()).contains(lost.get("chargeNo").asText());
        assertThat(export("purchase1", "oem-charges")).isEqualTo(200);
        assertThat(export("qa1", "oem-charges")).isEqualTo(403);
    }

    /** 审批、付款时：判不合格后已经退回或返工合格的批次算处置完，没处置完的照旧拦。 */
    @Test
    void statementCanBePaidOnceTheRejectedBatchIsDisposed() throws Exception {
        Case c = newCase(false);
        agree(c, "5");
        Batch b = make(c, 100, "RELEASED");
        JsonNode st = ok(statement(c));
        String url = "/api/statements/" + st.get("id").asLong();
        assertThat(st.get("offlineConfirmAllowed").asBoolean()).isTrue();
        ok(call("purchase1", url + "/offline-confirm", Map.of("confirmedOn", today.toString(), "reference", "回签", "password", PWD)));
        ok(call("purchase1", url + "/invoice", Map.of("invoiceNo", "INV-" + c.key, "invoiceDate", today.toString(), "amount", 500)));
        reject(b);
        Map<String, Object> approve = Map.of("password", PWD);
        refused(call("finance1", url + "/approve", approve), "已不是放行状态");
        int stock = onHand(b, main).intValueExact();
        Batch out = reworked(b, stock, stock);
        refused(call("finance1", url + "/approve", approve), "已不是放行状态");
        ok(release(out, "RELEASED"));
        ok(call("finance1", url + "/approve", approve));
        // 没有门户账号的凭书面确认
        long id = ok(charge(c, b, "FEE", "15")).get("id").asLong();
        ok(call("purchase1", "/api/oem-charges/" + id + "/offline-confirm", Map.of("confirmedOn", today.toString(), "reference", "函-2", "password", PWD)));
        assertThat(preview(c).get("goodsAmount").decimalValue()).isEqualByComparingTo("-15");
    }

    /** 加工费协议价：下委托单时带入并作为改价基准，没有价格权限的看不到。 */
    @Test
    void agreedFeeIsAppliedToNewOrders() throws Exception {
        Case c = newCase(false);
        assertThat(ok(create(c, 10)).get("processingUnitFee").isNull()).isTrue();
        refused(call("purchase1", "/api/supplier-prices", Map.of("supplierId", c.factory, "itemId", c.supplied, "unitPrice", 1, "validFrom", today.toString())), "是原料");
        agree(c, "4.2");
        JsonNode mo = ok(create(c, 10));
        assertThat(mo.get("processingUnitFee").isNull()).as("生产岗位看不到加工费").isTrue();
        long id = mo.get("id").asLong();
        assertThat(read("purchase1", url(id)).get("mo").get("processingUnitFee").decimalValue()).isEqualByComparingTo("4.2");
        assertThat(ok(call("purchase1", url(id) + "/processing-fee", Map.of("processingUnitFee", 4.5, "reason", "加急"))).get("change").isNull()).as("往上改要签批").isFalse();
        assertThat(audits("带入加工费协议价")).contains("当前岗位不可见").doesNotContain("单位加工费 4.2");
    }

    /** 委托单的预付款：按加工费合计封顶，放行结算时抵掉。 */
    @Test
    void aDepositOnAnOutsourcingOrderIsTakenOffItsStatement() throws Exception {
        Case c = newCase(false);
        long mo = ok(create(c, 100)).get("id").asLong();
        Map<String, Object> deposit = Map.of("moId", mo, "amount", 300, "dueOn", today.toString(), "terms", "开工前付三成");
        refused(call("purchase1", "/api/prepayments", deposit), "还没录加工费");
        ok(call("purchase1", url(mo) + "/processing-fee", Map.of("processingUnitFee", 10, "processingTaxRate", 6)));
        refused(call("purchase1", "/api/prepayments", with(deposit, "amount", 1001)), "最多还能预付 1000");
        String pre = "/api/prepayments/" + ok(call("purchase1", "/api/prepayments", deposit)).get("id").asLong();
        ok(call("finance1", pre + "/approve", Map.of("password", PWD)));
        ok(call("finance1", pre + "/pay", Map.of("payDate", today.toString())));

        ok(call("prod1", url(mo) + "/issue", Map.of()));
        Batch b = output(ok(complete(mo, done(100, today, List.of(lot(c.sourced, "S-1", 5))))));
        // 还没放行、没结算：不催着处理余额
        assertThat(read("finance1", "/api/prepayments").get(0).get("leftOver").asBoolean()).isFalse();
        ok(release(b, "RELEASED"));
        JsonNode st = ok(statement(c));
        String s = "/api/statements/" + st.get("id").asLong();
        ok(call("purchase1", s + "/offline-confirm", Map.of("confirmedOn", today.toString(), "reference", "回签", "password", PWD)));
        ok(call("purchase1", s + "/invoice", Map.of("invoiceNo", "PRE-1", "invoiceDate", today.toString(), "amount", st.get("totalAmount").decimalValue())));
        JsonNode approved = ok(call("finance1", s + "/approve", Map.of("password", PWD)));
        assertThat(approved.get("prepaidUsed").decimalValue()).isEqualByComparingTo("300");
        assertThat(approved.get("unpaid").decimalValue()).isEqualByComparingTo(st.get("totalAmount").decimalValue().subtract(new BigDecimal("300")));
    }
}
