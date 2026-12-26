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
import java.util.HashMap;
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
import com.cosmetic.scm.settlement.PurchaseFee;
import com.cosmetic.scm.settlement.PurchaseFeeRepository;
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

/** 采购杂费：登记、另一位财务签批，进这家单位的下一张对账单，作废对账单后放回。 */
@Tag("mysql")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-purchase-fee;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=20000")
class PurchaseFeeTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static final String URL = "/api/purchase-fees";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        MySqlTestDb.register(registry, "scm_purchase_fee");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired PartnerRepository partners;
    @Autowired ItemRepository items;
    @Autowired WarehouseRepository warehouses;
    @Autowired BatchRepository batches;
    @Autowired PurchaseFeeRepository fees;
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

    /** 没经过审核的单位：物流公司、检测机构只收费用，不供货。 */
    private Long payee(String code, PartnerKind kind) {
        Partner n = new Partner();
        n.setCode(code);
        n.setName(code + " 单位");
        n.setKind(kind);
        n.setQualified(false);
        return partners.save(n).getId();
    }

    private Map<String, Object> request(Long partner, String kind, String amount) {
        Map<String, Object> m = new HashMap<>();
        m.put("partnerId", partner);
        m.put("kind", kind);
        m.put("amount", new BigDecimal(amount));
        m.put("taxRate", new BigDecimal("9"));
        m.put("incurredOn", time.today().toString());
        m.put("description", kind + " 费用");
        return m;
    }

    private long approved(String buyer, String finance, Map<String, Object> request) throws Exception {
        long id = ok(buyer, URL, request).get("id").asLong();
        ok(finance, URL + "/" + id + "/approve", Map.of("password", PWD));
        return id;
    }

    private Map<String, Object> statement(Long partner) {
        return Map.of("supplierId", partner, "periodTo", time.today().toString());
    }

    private JsonNode view(String t, long id) throws Exception {
        for (JsonNode f : read(t, URL)) {
            if (f.get("id").asLong() == id) {
                return f;
            }
        }
        throw new AssertionError("列表里没有杂费 " + id);
    }

    private static void money(JsonNode node, String field, String expected) {
        assertThat(node.get(field).decimalValue()).as(field).isEqualByComparingTo(expected);
    }

    @Test
    void aCarrierIsPaidThroughItsOwnStatement() throws Exception {
        String buyer = login("purchase1");
        String finance = login("finance1");
        LocalDate today = time.today();
        Long carrier = payee("SUP-FEE-CARRIER", PartnerKind.SUPPLIER);
        JsonNode po = order(buyer, supplier("SUP-FEE-A"), "100");
        String poNo = po.get("poNo").asText();

        // 别的岗位看不到；客户不能收杂费；填错的说清楚
        for (String u : List.of("viewer1", "qa1", "sales1", "prod1")) {
            mvc.perform(get(URL).header("Authorization", "Bearer " + login(u))).andExpect(status().isForbidden());
        }
        call(buyer, URL, request(payee("CUS-FEE", PartnerKind.CUSTOMER), "FREIGHT", "10")).andExpect(status().isNotFound());
        Map<String, Object> bad = request(carrier, "FREIGHT", "654.32");
        bad.put("incurredOn", today.plusDays(1).toString());
        refused(buyer, URL, bad, "发生日期不能晚于今天");
        bad = request(carrier, "FREIGHT", "654.32");
        bad.remove("taxRate");
        refused(buyer, URL, bad, "请填写税率");

        // 物流公司没有自己的单子，给最近的全部单子选；写单号能找到别家的
        assertThat(read(buyer, URL + "/orders?partnerId=" + carrier).toString()).contains(poNo);
        assertThat(read(buyer, URL + "/orders?partnerId=" + carrier + "&keyword=" + poNo)).hasSize(1);
        Map<String, Object> freight = request(carrier, "FREIGHT", "654.32");
        freight.put("poId", po.get("id").asLong());
        long id = ok(buyer, URL, freight).get("id").asLong();
        String feeNo = view(buyer, id).get("feeNo").asText();

        // 没审批不能对账；采购不能审批；待办不带金额
        refused(buyer, "/api/statements", statement(carrier), "也没有已审批的杂费");
        call(buyer, URL + "/" + id + "/approve", Map.of("password", PWD)).andExpect(status().isForbidden());
        assertThat(read(finance, "/api/dashboard").toString()).contains("PURCHASE_FEE_APPROVE", feeNo).doesNotContain("654.32");
        // 同一张单又登记一笔运费，提醒可能重复，作废后不再提醒
        freight.put("amount", new BigDecimal("50"));
        JsonNode twice = ok(buyer, URL, freight);
        assertThat(twice.get("similar").toString()).contains(feeNo);
        ok(buyer, URL + "/" + twice.get("id").asLong() + "/cancel", Map.of("reason", "登记重了"));
        assertThat(view(buyer, id).get("similar")).isEmpty();
        ok(finance, URL + "/" + id + "/approve", Map.of("password", PWD));
        refused(finance, URL + "/" + id + "/approve", Map.of("password", PWD), "不能审批");
        // 自己登记的不能自己批
        long own = ok(finance, URL, request(carrier, "OTHER", "1")).get("id").asLong();
        refused(finance, URL + "/" + own + "/approve", Map.of("password", PWD), "不能是登记人");

        // 只有杂费也能生成对账单；对账截止日以后发生的不算；别家的单号不给物流公司看
        refused(buyer, "/api/statements", Map.of("supplierId", carrier, "periodTo", today.minusDays(1).toString()), "也没有已审批的杂费");
        JsonNode preview = read(buyer, "/api/statements/preview?supplierId=" + carrier + "&periodTo=" + today);
        assertThat(preview.get("lines")).hasSize(1);
        JsonNode st = ok(buyer, "/api/statements", statement(carrier));
        String url = "/api/statements/" + st.get("id").asLong();
        money(st, "totalAmount", "654.32");
        money(st, "taxAmount", "54.03");
        JsonNode line = st.get("lines").get(0);
        assertThat(line.get("feeNo").asText()).isEqualTo(feeNo);
        assertThat(line.get("itemName").asText()).isEqualTo("运费");
        assertThat(line.get("poNo").isNull()).isTrue();
        assertThat(view(buyer, id).get("statementNo").asText()).isEqualTo(st.get("statementNo").asText());
        refused(buyer, URL + "/" + id + "/cancel", Map.of("reason", "x"), "请先作废对账单");

        // 作废对账单放回去，重新生成一张，开票、审批、付款都照常
        ok(buyer, url + "/cancel", Map.of("reason", "重做"));
        assertThat(view(buyer, id).get("statusLabel").asText()).isEqualTo("待对账");
        st = ok(buyer, "/api/statements", statement(carrier));
        url = "/api/statements/" + st.get("id").asLong();
        ok(buyer, url + "/offline-confirm", Map.of("confirmedOn", today.toString(), "reference", "回签", "password", PWD));
        ok(buyer, url + "/invoice", Map.of("invoiceNo", "FEE-1", "invoiceDate", today.toString(), "amount", new BigDecimal("654.32")));
        ok(finance, url + "/approve", Map.of("password", PWD));
        JsonNode voucher = null;
        for (JsonNode v : read(finance, "/api/statements/finance-vouchers")) {
            voucher = st.get("statementNo").asText().equals(v.path("statementNo").asText()) ? v : voucher;
        }
        assertThat(voucher).isNotNull();
        assertThat(voucher.get("lines").get(0).get("feeNo").asText()).isEqualTo(feeNo);
        assertThat(voucher.get("lines").get(0).get("feeKind").asText()).isEqualTo("FREIGHT");
        assertThat(ok(finance, url + "/pay", Map.of("payDate", today.toString(), "amount", new BigDecimal("654.32"))).get("status").asText()).isEqualTo("PAID");

        // 导出和审计按价格权限
        mvc.perform(get("/api/reports/purchase-fees").header("Authorization", "Bearer " + buyer)).andExpect(status().isOk());
        String qa = login("qa1");
        mvc.perform(get("/api/reports/purchase-fees").header("Authorization", "Bearer " + qa)).andExpect(status().isForbidden());
        assertThat(read(qa, "/api/audit?q=" + feeNo).toString()).contains(feeNo).doesNotContain("654.32");
        mvc.perform(get("/api/attachments?ownerType=PURCHASE_FEE&ownerId=" + id).header("Authorization", "Bearer " + qa)).andExpect(status().isForbidden());
    }

    @Test
    void feesGoWithGoodsButAreNotCoveredByTheDeposit() throws Exception {
        String buyer = login("purchase1");
        String finance = login("finance1");
        String today = time.today().toString();
        Long s = supplier("SUP-FEE-B");
        JsonNode po = order(buyer, s, "50"); // 500 元
        long deposit = ok(buyer, "/api/prepayments", Map.of("poId", po.get("id").asLong(), "amount", 500, "dueOn", today, "terms", "全款")).get("id").asLong();
        ok(finance, "/api/prepayments/" + deposit + "/approve", Map.of("password", PWD));
        ok(finance, "/api/prepayments/" + deposit + "/pay", Map.of("payDate", today));
        Map<String, Object> mould = request(s, "MOULD", "300");
        mould.put("poId", po.get("id").asLong());
        approved(buyer, finance, mould);
        Batch b = receive(buyer, po, "30");

        // 货款 300 用预付款抵，模具费 300 另付
        JsonNode st = ok(buyer, "/api/statements", statement(s));
        String url = "/api/statements/" + st.get("id").asLong();
        money(st, "totalAmount", "600");
        assertThat(st.get("lines")).hasSize(2);
        assertThat(st.get("lines").get(1).get("poNo").asText()).isEqualTo(po.get("poNo").asText());
        assertThat(st.get("taxBreakdown")).hasSize(2);
        ok(buyer, url + "/offline-confirm", Map.of("confirmedOn", today, "reference", "回签", "password", PWD));
        ok(buyer, url + "/invoice", Map.of("invoiceNo", "FEE-2", "invoiceDate", today, "amount", 600));
        // 货有问题照旧拦，杂费不影响判断
        b = batches.findById(b.getId()).orElseThrow();
        b.setStatus(BatchStatus.FROZEN);
        batches.save(b);
        refused(finance, url + "/approve", Map.of("password", PWD), "已不是放行状态");
        b = batches.findById(b.getId()).orElseThrow();
        b.setStatus(BatchStatus.RELEASED);
        batches.save(b);
        JsonNode done = ok(finance, url + "/approve", Map.of("password", PWD));
        money(done, "prepaidUsed", "300");
        money(done, "unpaid", "300");
    }

    @Test
    void suppliersAndFactoriesSeeTheFeeOnTheirStatement() throws Exception {
        String buyer = login("purchase1");
        String finance = login("finance1");
        for (String[] who : new String[][] {{"SUP-HC", "sup1", "/api/portal/supplier/statements"}, {"OEM-A3", "oem1", "/api/portal/oem/statements"}}) {
            Long p = partners.findAll().stream().filter(x -> who[0].equals(x.getCode())).findFirst().orElseThrow().getId();
            long id = approved(buyer, finance, request(p, "TEST", "88"));
            JsonNode st = ok(buyer, "/api/statements", Map.of("supplierId", p, "periodTo", time.today().toString(), "allowNegative", true));
            String feeNo = view(buyer, id).get("feeNo").asText();
            assertThat(st.get("lines").toString()).contains(feeNo);
            assertThat(read(login(who[1]), who[2]).toString()).contains(feeNo, "TEST 费用").doesNotContain("purchase1 登记");
            ok(login(who[1]), who[2] + "/" + st.get("id").asLong() + "/confirm", Map.of());
        }
    }

    @Test
    void approvedFeesAreNotForgotten() throws Exception {
        String buyer = login("purchase1");
        long id = approved(buyer, login("finance1"), request(payee("SUP-FEE-OLD", PartnerKind.SUPPLIER), "TEST", "77"));
        String feeNo = view(buyer, id).get("feeNo").asText();
        assertThat(read(buyer, "/api/dashboard").toString()).doesNotContain(feeNo);
        PurchaseFee f = fees.findById(id).orElseThrow();
        f.setApprovedAt(time.now().minusDays(31));
        fees.save(f);
        assertThat(read(buyer, "/api/dashboard").toString()).contains("PURCHASE_FEE_UNBILLED", feeNo);
    }

    @Test
    void aFeeIsBilledOnce() throws Exception {
        String buyer = login("purchase1");
        String finance = login("finance1");
        // 6 个人同时生成对账单，只成一张
        Long a = payee("SUP-FEE-RACE", PartnerKind.SUPPLIER);
        approved(buyer, finance, request(a, "FREIGHT", "100"));
        assertThat(race(i -> call(buyer, "/api/statements", statement(a)).andReturn().getResponse().getStatus())).isEqualTo(1);
        // 一边作废一边生成对账单，只成一个：作废了的不能留在对账单里
        for (int round = 0; round < 4; round++) {
            Long p = payee("SUP-FEE-RACE" + round, PartnerKind.SUPPLIER);
            long id = approved(buyer, finance, request(p, "FREIGHT", "100"));
            assertThat(race(i -> (i % 2 == 0 ? call(buyer, "/api/statements", statement(p)) : call(buyer, URL + "/" + id + "/cancel", Map.of("reason", "不付了")))
                    .andReturn().getResponse().getStatus())).isEqualTo(1);
            PurchaseFee f = fees.findById(id).orElseThrow();
            assertThat(f.getStatementId() != null).isNotEqualTo(f.getCancelReason() != null);
        }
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
