package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;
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
import com.cosmetic.scm.notify.NotifyService;
import com.cosmetic.scm.security.UserRepository;
import com.cosmetic.scm.security.UserService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 受托厂承诺的交期和延期原因、总览提醒、每天发给受托厂的邮件，以及受托厂评分。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestPropertySource(properties = {"spring.datasource.url=jdbc:h2:mem:scm-oem-delivery;MODE=MySQL;DB_CLOSE_DELAY=-1", "spring.mail.host=smtp.test.invalid", "scm.notify.mail-to=qa@test.invalid"})
class OemDeliveryTest {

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
    @Autowired NotifyService notify;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean JavaMailSender mail;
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

    private String audits(String text) throws Exception {
        return send("qso1", get("/api/audit").param("q", text)).text();
    }

    private Reply progress(Case c, long mo, String stage, Integer days, String cause, String note) throws Exception {
        return call(c.portal(), "/api/portal/oem/orders/" + mo + "/progress",
                with(Map.of("stage", stage), "promiseDate", days == null ? null : today.plusDays(days).toString(), "delayCause", cause, "note", note));
    }

    /** 总览里这张单的某种待办，没有的为空。 */
    private JsonNode todo(long mo, String kind) throws Exception {
        String no = read("prod1", url(mo)).get("mo").get("moNo").asText();
        for (JsonNode t : read("prod1", "/api/dashboard").get("todos")) {
            if (kind.equals(t.get("kind").asText()) && no.equals(t.get("ref").asText())) {
                return t;
            }
        }
        return null;
    }

    private JsonNode performance(Case c, String query) throws Exception {
        for (JsonNode r : read("prod1", "/api/mfg-orders/factory-performance" + query)) {
            if (r.get("factoryId").asLong() == c.factory) {
                return r;
            }
        }
        throw new AssertionError("没有这家受托厂");
    }

    private void email(Case c, String address) {
        jdbc.update("update app_user set email = ? where username = ?", address, c.portal());
    }

    private SimpleMailMessage mailTo(String address) {
        clearInvocations(mail);
        notify.sendScheduled();
        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail, atLeast(0)).send(sent.capture());
        return sent.getAllValues().stream().filter(m -> List.of(m.getTo()).contains(address)).findFirst().orElse(null);
    }

    /** 第一次承诺记下来不再变；往后改要选原因、写说明，提前的不用。计划日期是 10 天后。 */
    @Test
    void laterPromisesNeedAReasonAndTheFirstOneIsKept() throws Exception {
        Case c = newCase(true);
        Case other = newCase(true);
        long id = ok(create(c, 100)).get("id").asLong();
        refused(call(c.portal(), "/api/portal/oem/orders/" + id + "/reply", Map.of("reply", "CONFIRMED", "promiseDate", today.plusDays(11).toString())), "晚于计划日期", "延期原因");
        refused(call(c.portal(), "/api/portal/oem/orders/" + id + "/reply", Map.of("reply", "CONFIRMED", "promiseDate", today.minusDays(1).toString())), "不能早于今天");
        assertThat(portalOrder(c, id).get("replyState").asText()).as("没保存").isEqualTo("WAITING");
        ok(call(c.portal(), "/api/portal/oem/orders/" + id + "/reply", Map.of("reply", "CONFIRMED", "promiseDate", today.plusDays(9).toString())));
        assertThat(portalOrder(c, id).get("promiseDate").asText()).isEqualTo(today.plusDays(9).toString());
        assertThat(todo(id, "MO_FACTORY_PROMISE")).as("早于计划").isNull();

        refused(progress(c, id, "SCHEDULED", 10, null, "晚一天"), "比上次承诺的", "延期原因");
        refused(progress(c, id, "SCHEDULED", 10, "CAPACITY", " "), "写清情况");
        assertThat(progress(other, id, "SCHEDULED", 10, "CAPACITY", "x").status()).isEqualTo(404);
        ok(progress(c, id, "SCHEDULED", 12, "CAPACITY", "灌装线排到 12 天后"));
        JsonNode o = portalOrder(c, id);
        assertThat(o.get("promiseDate").asText()).isEqualTo(today.plusDays(12).toString());
        assertThat(o.get("firstPromiseDate").asText()).isEqualTo(today.plusDays(9).toString());
        assertThat(o.get("progress").findValuesAsText("delayCauseLabel")).contains("产能或排期");
        JsonNode late = todo(id, "MO_FACTORY_PROMISE");
        assertThat(late.get("level").asText()).as("晚 2 天").isEqualTo("warn");
        assertThat(late.get("detail").asText()).contains("晚 2 天", "产能或排期", "灌装线排到");

        // 线下登记：只给生产和管理员，写明答复人
        Map<String, Object> offline = Map.of("promiseDate", today.plusDays(20).toString(), "factoryPerson", "王工", "note", "邮件答复，设备大修", "delayCause", "EQUIPMENT");
        assertThat(call("qa1", url(id) + "/factory-promise", offline).status()).isEqualTo(403);
        assertThat(call(c.portal(), url(id) + "/factory-promise", offline).status()).isEqualTo(403);
        refused(call("prod1", url(id) + "/factory-promise", Map.of("promiseDate", today.plusDays(20).toString(), "factoryPerson", "王工", "note", "邮件答复")), "延期原因");
        ok200(call("prod1", url(id) + "/factory-promise", offline));
        refused(call("prod1", url(id) + "/factory-promise", offline), "不用登记");
        assertThat(todo(id, "MO_FACTORY_PROMISE").get("level").asText()).as("晚 10 天").isEqualTo("bad");
        assertThat(read("prod1", url(id) + "/oem").get("progress").findValuesAsText("factoryPerson")).contains("王工");
        assertThat(audits("登记受托厂承诺交期")).contains("王工", "设备故障");
        // 提前不用写原因，进度里不改交期的也不用
        ok(progress(c, id, "SCHEDULED", 8, null, null));
        ok(progress(c, id, "SCHEDULED", 8, null, null));
        JsonNode mo = read("prod1", url(id)).get("mo");
        assertThat(mo.get("promisedDate").asText()).isEqualTo(today.plusDays(8).toString());
        assertThat(mo.get("firstPromisedDate").asText()).isEqualTo(today.plusDays(9).toString());
    }

    @Test
    void goingBackAStageNeedsANote() throws Exception {
        Case c = newCase(true);
        long id = order(c, 100);
        ok(progress(c, id, "TESTING", null, null, null));
        refused(progress(c, id, "PRODUCING", null, null, null), "检验中", "写清原因");
        ok(progress(c, id, "PRODUCING", null, null, "返工"));
        ok(progress(c, id, "NOTE", null, null, "备注不算进度"));
        // 分批完工以后做下一批，从头开始不用写
        ok(submit(c, id, report(today, List.of(lot(c.sourced, "A", 2)), "actualQty", 40, "moreBatches", true, "used", List.of(Map.of("batchId", supplied(c).getId(), "qty", 4)))));
        ok(complete(id, done(40, today, List.of(lot(c.sourced, "A", 2)), "moreBatches", true, "used", List.of(Map.of("batchId", supplied(c).getId(), "qty", 4)))));
        ok(progress(c, id, "SCHEDULED", null, null, null));
    }

    /** 总览：接单 2 天没报交期、承诺的日子过了、申报退回 2 天没重报。 */
    @Test
    void overviewChasesMissingAndBrokenPromises() throws Exception {
        Case c = newCase(true);
        long id = order(c, 100);
        ok(progress(c, id, "CONFIRMED", null, null, null));
        assertThat(todo(id, "MO_FACTORY_PROMISE")).isNull();
        jdbc.update("update mo_factory_reply set created_at = ? where mo_id = ?", today.minusDays(3).atStartOfDay(), id);
        assertThat(todo(id, "MO_FACTORY_PROMISE").get("label").asText()).contains("还没回复交期");
        ok(progress(c, id, "PRODUCING", 5, null, null));
        jdbc.update("update mfg_order set promised_date = ? where id = ?", today.minusDays(1), id);
        assertThat(todo(id, "MO_FACTORY_PROMISE").get("level").asText()).isEqualTo("bad");
        assertThat(portalOrder(c, id).get("promisePassed").asBoolean()).isTrue();

        ok(submit(c, id, report(today, List.of(lot(c.sourced, "A", 5)))));
        assertThat(todo(id, "MO_FACTORY_PROMISE")).as("已经申报，等品牌方入库").isNull();
        ok(call("prod1", url(id) + "/oem/return", Map.of("note", "报告编号不符")));
        assertThat(todo(id, "OEM_REPORT_RETURNED")).isNull();
        jdbc.update("update oem_report set reviewed_at = ? where mo_id = ?", today.minusDays(3).atStartOfDay(), id);
        assertThat(todo(id, "OEM_REPORT_RETURNED").get("detail").asText()).contains("报告编号不符");
        assertThat(performance(c, "").get("returnedReports").asInt()).isEqualTo(1);
    }

    /** 邮件只有本厂的事，不带金额；停用、没邮箱的不发，手工发送不发。 */
    @Test
    void factoriesAreMailedOnlyTheirOwnItems() throws Exception {
        Case c = newCase(true);
        Case other = newCase(true);
        email(c, "c@factory.invalid");
        long fresh = ok(create(c, 100)).get("id").asLong();
        long due = order(c, 100);
        ok(progress(c, due, "PRODUCING", 2, null, null));
        long returned = order(c, 100);
        ok(progress(c, returned, "PRODUCING", 9, null, null));
        ok(submit(c, returned, report(today, List.of(lot(c.sourced, "A", 5)))));
        ok(call("prod1", url(returned) + "/oem/return", Map.of("note", "内部才写的退回原因")));
        long foreign = ok(create(other, 100)).get("id").asLong();
        jdbc.update("update partner set license_expiry = ? where id = ?", today.plusDays(5), c.factory);

        SimpleMailMessage m = mailTo("c@factory.invalid");
        assertThat(m.getSubject()).startsWith("委托生产提醒").contains("受托厂门户");
        assertThat(m.getText()).contains("新委托单待接单", no(fresh), "交期临近", no(due), "完工申报被退回", no(returned), "来料待签收", "物料验收结果待确认", "生产许可证快到期")
                .doesNotContain(no(foreign), "内部才写的退回原因", "供料", "物料待检");
        assertThat(m.getText().indexOf("完工申报被退回")).as("紧急的在前").isLessThan(m.getText().indexOf("新委托单待接单"));
        assertThat(notify.status().factories()).extracting(NotifyService.PersonView::email).containsExactly("c@factory.invalid");
        clearInvocations(mail);
        as("admin", () -> notify.sendNow());
        ArgumentCaptor<SimpleMailMessage> manual = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail, atLeast(0)).send(manual.capture());
        assertThat(manual.getAllValues()).noneMatch(x -> List.of(x.getTo()).contains("c@factory.invalid"));

        ok(call(c.portal(), "/api/portal/oem/orders/" + fresh + "/reply", Map.of("reply", "CONFIRMED")));
        assertThat(mailTo("c@factory.invalid").getText()).doesNotContain("待接单").contains("待回复交期");
        jdbc.update("update app_user set enabled = false where username = ?", c.portal());
        assertThat(mailTo("c@factory.invalid")).isNull();
        email(c, null);
    }

    /** 评分手算：2 批放行、1 张整批报废、1 批没判定；3 张完工 2 张准时，另有 1 张超期；1 张超耗；审核合格。 */
    @Test
    void scoreMatchesTheHandCalculation() throws Exception {
        Case c = newCase(true);
        long good = order(c, 100);
        ok(progress(c, good, "PRODUCING", 9, null, null));
        ok(progress(c, good, "TESTING", 12, "QUALITY", "复检"));
        ok(release(output(ok(complete(good, done(100, today, List.of(lot(c.sourced, "A", 5)))))), "RELEASED"));
        long over = order(c, 100);
        ok(call("prod1", url(over) + "/supplement", Map.of("itemId", c.supplied, "qty", 1, "reason", "洒了")));
        ok(release(output(ok(complete(over, done(100, today, List.of(lot(c.sourced, "B", 5)))))), "RELEASED"));
        long late = order(c, 100);
        ok(complete(late, done(100, today, List.of(lot(c.sourced, "C", 5)))));
        jdbc.update("update mfg_order set planned_date = ? where id = ?", today.minusDays(4), late);
        long scrapped = order(c, 100);
        ok(call("qa1", url(scrapped) + "/scrap", Map.of("reason", "乳化失败", "password", PWD)));
        long open = order(c, 100);
        jdbc.update("update mfg_order set planned_date = ? where id = ?", today.minusDays(4), open);

        JsonNode r = performance(c, "");
        assertThat(List.of(r.get("judged").asInt(), r.get("failed").asInt(), r.get("scrapped").asInt())).containsExactly(3, 1, 1);
        assertThat(List.of(r.get("due").asInt(), r.get("onTime").asInt(), r.get("overdueOpen").asInt())).containsExactly(4, 2, 1);
        assertThat(List.of(r.get("measured").asInt(), r.get("overused").asInt())).containsExactly(3, 1);
        assertThat(List.of(r.get("promised").asInt(), r.get("promiseKept").asInt(), r.get("delays").asInt())).containsExactly(1, 1, 1);
        // 2/3 × 40 + 2/4 × 30 + 2/3 × 10 + 20 = 68.33
        assertThat(r.get("score").asInt()).isEqualTo(68);
        assertThat(r.get("grade").asText()).isEqualTo("C");
        JsonNode past = performance(c, "?from=" + today.minusDays(60) + "&to=" + today.minusDays(30));
        assertThat(past.get("due").asInt()).as("以前的期间不算现在超期的").isZero();
        assertThat(past.get("score").asInt()).as("只剩审核").isEqualTo(100);
        refused(send("prod1", get("/api/mfg-orders/factory-performance?from=" + today + "&to=" + today.minusDays(1))), "开始日期");
        assertThat(send(c.portal(), get("/api/mfg-orders/factory-performance")).status()).isEqualTo(403);
        mvc.perform(get("/api/reports/factory-performance").header("Authorization", "Bearer " + tokens.get("prod1"))).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        // 供应商审核页不再只按审核给受托厂打分
        for (JsonNode p : read("qa1", "/api/qms/audit-partners")) {
            if (p.get("partnerId").asLong() == c.factory) {
                assertThat(p.get("grade").isNull()).isTrue();
            }
        }
    }

    private String no(long mo) throws Exception {
        return read("prod1", url(mo)).get("mo").get("moNo").asText();
    }

    private void ok200(Reply r) {
        assertThat(r.status()).as(r.text()).isEqualTo(200);
    }
}
