package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.master.WarehouseRepository;
import com.cosmetic.scm.settlement.SupplierPrepaymentRepository;
import com.cosmetic.scm.settlement.SupplierStatementRepository;
import com.cosmetic.scm.support.MySqlTestDb;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 预付款：申请、另一位财务签批、付款，对账单审批时抵扣，用不完的退回。 */
@Tag("mysql")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-prepayment;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=20000")
class SupplierPrepaymentTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static final String URL = "/api/prepayments";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        MySqlTestDb.register(registry, "scm_prepayment");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired PartnerRepository partners;
    @Autowired ItemRepository items;
    @Autowired WarehouseRepository warehouses;
    @Autowired BatchRepository batches;
    @Autowired SupplierPrepaymentRepository prepayments;
    @Autowired SupplierStatementRepository statements;
    @Autowired TimeProvider time;
    @Autowired SupplierSteps suppliers;

    private String login(String u) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", u, "password", "admin".equals(u) ? "Admin@123456" : PWD)))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("token").asText();
    }

    private ResultActions call(String t, String url, Object body) throws Exception {
        return mvc.perform(post(url).header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode ok(String t, String url, Object body) throws Exception {
        return body(call(t, url, body).andExpect(status().isOk()));
    }

    private void refused(String t, String url, Object body, String message) throws Exception {
        call(t, url, body).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString(message)));
    }

    private JsonNode read(String t, String url) throws Exception {
        return body(mvc.perform(get(url).header("Authorization", "Bearer " + t)).andExpect(status().isOk()));
    }

    private Long supplier(String code) {
        Partner n = new Partner();
        n.setCode(code);
        n.setName(code + " 供应商");
        n.setKind(PartnerKind.SUPPLIER);
        return suppliers.qualify(partners.save(n).getId());
    }

    /** 单价 10 的甘油采购单。 */
    private JsonNode order(String buyer, Long supplier, String qty) throws Exception {
        Long glycerin = items.findAll().stream().filter(i -> "RM-GLY-002".equals(i.getCode())).findFirst().orElseThrow().getId();
        return ok(buyer, "/api/purchase-orders", Map.of("supplierId", supplier, "expectedDate", time.today().toString(),
                "lines", List.of(Map.of("itemId", glycerin, "qty", new BigDecimal(qty), "unitPrice", new BigDecimal("10"), "taxRate", BigDecimal.ZERO))));
    }

    /** 收货并放行。 */
    private Batch receive(String buyer, JsonNode po, String qty) throws Exception {
        Long wh = warehouses.findAll().stream().filter(w -> "WH-MAIN".equals(w.getCode())).findFirst().orElseThrow().getId();
        JsonNode r = ok(buyer, "/api/purchase-orders/" + po.get("id").asLong() + "/receipts", Map.of("lines", List.of(Map.of(
                "poLineId", po.get("lines").get(0).get("id").asLong(), "qty", new BigDecimal(qty), "extBatchNo", "EXT-" + System.nanoTime(), "warehouseId", wh))));
        Batch b = batches.findByBatchNo(r.get("batchNos").get(0).asText()).orElseThrow();
        b.setStatus(BatchStatus.RELEASED);
        return batches.save(b);
    }

    private Map<String, Object> request(JsonNode po, String amount) {
        return Map.of("poId", po.get("id").asLong(), "amount", new BigDecimal(amount), "dueOn", time.today().toString(), "terms", "合同约定下单付定金");
    }

    private long paid(String buyer, String finance, JsonNode po, String amount) throws Exception {
        long id = ok(buyer, URL, request(po, amount)).get("id").asLong();
        ok(finance, URL + "/" + id + "/approve", Map.of("password", PWD));
        ok(finance, URL + "/" + id + "/pay", Map.of("payDate", time.today().toString(), "referenceNo", "BANK-" + id));
        return id;
    }

    /** 生成对账单，走到已登记发票，等审批。 */
    private JsonNode invoiced(String buyer, Long supplier) throws Exception {
        JsonNode st = ok(buyer, "/api/statements", Map.of("supplierId", supplier, "periodTo", time.today().toString()));
        long id = st.get("id").asLong();
        ok(buyer, "/api/statements/" + id + "/offline-confirm", Map.of("confirmedOn", time.today().toString(), "reference", "回签", "password", PWD));
        return ok(buyer, "/api/statements/" + id + "/invoice", Map.of("invoiceNo", "INV-" + id, "invoiceDate", time.today().toString(), "amount", st.get("totalAmount").decimalValue()));
    }

    private static void money(JsonNode node, String field, String expected) {
        assertThat(node.get(field).decimalValue()).as(field).isEqualByComparingTo(expected);
    }

    private JsonNode view(String t, long id) throws Exception {
        for (JsonNode p : read(t, URL)) {
            if (p.get("id").asLong() == id) {
                return p;
            }
        }
        throw new AssertionError("列表里没有预付款 " + id);
    }

    @Test
    void aDepositIsApprovedPaidAndTakenOffTheStatements() throws Exception {
        String buyer = login("purchase1");
        String finance = login("finance1");
        Long s = supplier("SUP-PP-A");
        LocalDate today = time.today();
        JsonNode po = order(buyer, s, "100"); // 1000 元
        String no = po.get("poNo").asText();

        // 别的岗位看不到；一张单不能付超过合计
        for (String u : List.of("viewer1", "qa1", "sales1", "prod1")) {
            mvc.perform(get(URL).header("Authorization", "Bearer " + login(u))).andExpect(status().isForbidden());
        }
        refused(buyer, URL, Map.of("amount", 1, "dueOn", today.toString(), "terms", "x"), "请选择一张采购单或委托单");
        refused(buyer, URL, request(po, "1000.01"), "最多还能预付 1000.00");
        long id = ok(buyer, URL, request(po, "700")).get("id").asLong();
        refused(buyer, URL, request(po, "300.01"), "最多还能预付 300.00");
        JsonNode option = read(buyer, URL + "/orders?partnerId=" + s).get(0);
        assertThat(option.get("orderNo").asText()).isEqualTo(no);
        money(option, "available", "300");

        // 采购不能审批；没审批的不能付；审批后才能付，付完进余额
        call(buyer, URL + "/" + id + "/approve", Map.of("password", PWD)).andExpect(status().isForbidden());
        refused(finance, URL + "/" + id + "/pay", Map.of("payDate", today.toString()), "待审批");
        assertThat(read(finance, "/api/dashboard").toString()).contains("PREPAYMENT_APPROVE").doesNotContain("700");
        ok(finance, URL + "/" + id + "/approve", Map.of("password", PWD));
        assertThat(read(finance, "/api/dashboard").toString()).contains("PREPAYMENT_PAY");
        refused(finance, URL + "/" + id + "/pay", Map.of("payDate", today.plusDays(1).toString()), "付款日期");
        ok(finance, URL + "/" + id + "/pay", Map.of("payDate", today.toString(), "referenceNo", "BANK-1"));
        refused(finance, URL + "/" + id + "/cancel", Map.of("reason", "不要了"), "登记退回");
        money(read(finance, "/api/statements/summary"), "apPrepaidBalance", "700");

        // 自己申请的不能自己批
        long own = ok(finance, URL, request(po, "100")).get("id").asLong();
        refused(finance, URL + "/" + own + "/approve", Map.of("password", PWD), "不能是申请人");
        assertThat(ok(buyer, URL + "/" + own + "/cancel", Map.of("reason", "多申请了")).get("status").asText()).isEqualTo("CANCELLED");

        // 第一批 500：全部用预付款抵掉，不用付钱
        receive(buyer, po, "50");
        JsonNode first = invoiced(buyer, s);
        String url = "/api/statements/" + first.get("id").asLong();
        money(read(finance, URL + "/statements/" + first.get("id").asLong()).get(0), "suggested", "500");
        JsonNode done = ok(finance, url + "/approve", Map.of("password", PWD));
        assertThat(done.get("status").asText()).isEqualTo("PAID");
        money(done, "prepaidUsed", "500");
        money(view(finance, id), "balance", "200");

        // 没付过钱，撤回审批把抵扣放回去，记录留着；再审批一次
        JsonNode back = ok(finance, url + "/withdraw-approval", Map.of("reason", "发票要核对", "password", PWD));
        assertThat(back.get("status").asText()).isEqualTo("INVOICED");
        money(back, "paidAmount", "0");
        assertThat(back.get("payments").size()).isEqualTo(2);
        money(view(finance, id), "balance", "700");
        ok(finance, url + "/approve", Map.of("password", PWD));

        // 第二批 500：抵剩下的 200，差额付现金，付过钱的不能撤回
        receive(buyer, po, "50");
        assertThat(read(finance, "/api/dashboard").toString()).doesNotContain("PREPAYMENT_LEFT");
        JsonNode second = invoiced(buyer, s);
        String url2 = "/api/statements/" + second.get("id").asLong();
        JsonNode approved = ok(finance, url2 + "/approve", Map.of("password", PWD));
        assertThat(approved.get("status").asText()).isEqualTo("APPROVED");
        money(approved, "unpaid", "300");
        // 给财务系统的凭证写明抵了多少，只剩 300 要付
        JsonNode voucher = null;
        for (JsonNode v : read(finance, "/api/statements/finance-vouchers")) {
            voucher = second.get("statementNo").asText().equals(v.path("statementNo").asText()) ? v : voucher;
        }
        assertThat(voucher).isNotNull();
        money(voucher, "prepaidUsed", "200");
        money(voucher, "unpaid", "300");
        refused(finance, url2 + "/pay", Map.of("payDate", today.toString(), "amount", 300.01), "超过未付金额");
        JsonNode closed = ok(finance, url2 + "/pay", Map.of("payDate", today.toString(), "amount", 300));
        assertThat(closed.get("status").asText()).isEqualTo("PAID");
        refused(finance, url2 + "/withdraw-approval", Map.of("reason", "x", "password", PWD), "已有收付款记录");
        JsonNode end = view(finance, id);
        assertThat(end.get("statusLabel").asText()).isEqualTo("已抵扣完");
        // 付款 1 条，抵扣、撤回、再抵扣、第二张抵扣
        assertThat(end.get("records").size()).isEqualTo(5);

        // 收齐了不能再申请预付款；导出按价格权限
        refused(buyer, URL, request(po, "1"), "不用再付预付款");
        mvc.perform(get("/api/reports/prepayments").header("Authorization", "Bearer " + buyer)).andExpect(status().isOk());
        mvc.perform(get("/api/reports/prepayments").header("Authorization", "Bearer " + login("qa1"))).andExpect(status().isForbidden());
        // 审计里的金额只给有价格权限的看
        assertThat(read(login("qa1"), "/api/audit?q=" + end.get("prepayNo").asText()).toString()).doesNotContain("700");
    }

    @Test
    void leftoversGoToAnotherStatementOrBackToUs() throws Exception {
        String buyer = login("purchase1");
        String finance = login("finance1");
        Long s = supplier("SUP-PP-B");
        LocalDate today = time.today();
        JsonNode cancelled = order(buyer, s, "50");
        long id = paid(buyer, finance, cancelled, "400");
        long unpaid = ok(buyer, URL, request(cancelled, "50")).get("id").asLong();
        assertThat(view(finance, id).get("leftOver").asBoolean()).isFalse();
        ok(buyer, "/api/purchase-orders/" + cancelled.get("id").asLong() + "/close", Map.of("reason", "不买了"));

        // 单子取消：没付的不能再批，付了的提醒处理余额
        refused(finance, URL + "/" + unpaid + "/approve", Map.of("password", PWD), "请作废这笔预付款");
        assertThat(view(finance, id).get("leftOver").asBoolean()).isTrue();
        assertThat(read(buyer, "/api/dashboard").toString()).contains("PREPAYMENT_LEFT", "PREPAYMENT_VOID");

        // 另一张采购单的对账单：审批时不自动抵，财务手工抵一部分，剩下的对方退回
        JsonNode po = order(buyer, s, "30");
        receive(buyer, po, "30");
        long st = invoiced(buyer, s).get("id").asLong();
        String offset = URL + "/statements/" + st;
        refused(finance, offset, Map.of("prepaymentId", id, "amount", 100), "只有已审批");
        assertThat(ok(finance, "/api/statements/" + st + "/approve", Map.of("password", PWD)).get("prepaidUsed").decimalValue()).isEqualByComparingTo("0");
        refused(finance, offset, Map.of("prepaymentId", id, "amount", 300.01), "最多能抵 300.00");
        long other = paid(buyer, finance, order(buyer, supplier("SUP-PP-C"), "10"), "10");
        call(finance, offset, Map.of("prepaymentId", other, "amount", 10)).andExpect(status().isNotFound());
        call(buyer, offset, Map.of("prepaymentId", id, "amount", 100)).andExpect(status().isForbidden());
        money(ok(finance, offset, Map.of("prepaymentId", id, "amount", 250)), "unpaid", "50");

        refused(finance, URL + "/" + id + "/refund", Map.of("refundDate", today.toString(), "amount", 150.01), "超过");
        JsonNode end = ok(finance, URL + "/" + id + "/refund", Map.of("refundDate", today.toString(), "amount", 150, "referenceNo", "IN-1"));
        money(end, "balance", "0");
        assertThat(end.get("statusLabel").asText()).isEqualTo("已抵扣和退回");
        refused(finance, URL + "/" + id + "/refund", Map.of("refundDate", today.toString(), "amount", 1), "超过");
        assertThat(read(buyer, "/api/dashboard").toString()).doesNotContain("PREPAYMENT_LEFT");
    }

    @Test
    void concurrentRequestsCannotOverdraw() throws Exception {
        String buyer = login("purchase1");
        String finance = login("finance1");
        Long s = supplier("SUP-PP-D");
        // 同时申请：一张 1000 的采购单，6 个人各申请 400，只能成 2 笔
        JsonNode po = order(buyer, s, "100");
        assertThat(race(i -> call(buyer, URL, request(po, "400")).andReturn().getResponse().getStatus())).isEqualTo(2);

        // 同一笔余额 100：3 张对账单各抵 100，加 3 次退回，只成一次
        JsonNode source = order(buyer, s, "10");
        long id = paid(buyer, finance, source, "100");
        List<Long> sts = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            receive(buyer, order(buyer, s, "20"), "20");
            long st = invoiced(buyer, s).get("id").asLong();
            ok(finance, "/api/statements/" + st + "/approve", Map.of("password", PWD));
            sts.add(st);
        }
        assertThat(race(i -> (i < 3 ? call(finance, URL + "/statements/" + sts.get(i), Map.of("prepaymentId", id, "amount", 100))
                : call(finance, URL + "/" + id + "/refund", Map.of("refundDate", time.today().toString(), "amount", 100))).andReturn().getResponse().getStatus())).isEqualTo(1);
        assertThat(prepayments.findById(id).orElseThrow().balance()).isEqualByComparingTo("0");
        BigDecimal offset = sts.stream().map(x -> statements.findById(x).orElseThrow().getPaidAmount()).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(offset.add(prepayments.findById(id).orElseThrow().getRefundedAmount())).isEqualByComparingTo("100");
    }

    private interface Attempt {
        int run(int i) throws Exception;
    }

    /** 6 个线程同时做，返回成功几个。 */
    private static long race(Attempt attempt) throws Exception {
        var pool = Executors.newFixedThreadPool(6);
        try {
            List<Callable<Integer>> jobs = IntStream.range(0, 6).<Callable<Integer>>mapToObj(i -> () -> attempt.run(i)).toList();
            long won = 0;
            for (Future<Integer> f : pool.invokeAll(jobs)) {
                int code = f.get();
                assertThat(code).isIn(200, 400);
                won += code == 200 ? 1 : 0;
            }
            return won;
        } finally {
            pool.shutdownNow();
        }
    }
}
