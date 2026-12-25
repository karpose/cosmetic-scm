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
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.StockRepository;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.master.WarehouseRepository;
import com.cosmetic.scm.purchase.PurchaseOrder;
import com.cosmetic.scm.purchase.PurchaseOrderRepository;
import com.cosmetic.scm.security.UserRepository;
import com.cosmetic.scm.security.UserService;
import com.cosmetic.scm.supplierreturn.ReplacementReminder;
import com.cosmetic.scm.supplierreturn.SupplierReturn;
import com.cosmetic.scm.supplierreturn.SupplierReturnRepository;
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

/** 供应商换货：换来的货另成一批、按原单价结算，不动原采购单；同时收不会超。 */
@Tag("mysql")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-replacement;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=20000")
class SupplierReplacementTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static final String RETURNS = "/api/supplier-returns/";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        MySqlTestDb.register(registry, "scm_replacement");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired PartnerRepository partners;
    @Autowired ItemRepository items;
    @Autowired WarehouseRepository warehouses;
    @Autowired BatchRepository batches;
    @Autowired StockRepository stocks;
    @Autowired UserRepository users;
    @Autowired UserService userService;
    @Autowired TimeProvider time;
    @Autowired PurchaseOrderRepository orders;
    @Autowired SupplierReturnRepository returns;
    @Autowired ReplacementReminder reminder;
    @Autowired SupplierSteps suppliers;

    private String login(String u) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", u, "password", PWD)))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("token").asText();
    }

    private ResultActions call(String t, String url, Object body) throws Exception {
        return mvc.perform(post(url).header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode read(String t, String url) throws Exception {
        return body(mvc.perform(get(url).header("Authorization", "Bearer " + t)).andExpect(status().isOk()));
    }

    /** username 为空的没有门户账号。 */
    private Long supplier(String code, String username) {
        Partner p = partners.findByCode(code).orElseGet(() -> {
            Partner n = new Partner();
            n.setCode(code);
            n.setName(code + " 供应商");
            n.setKind(PartnerKind.SUPPLIER);
            return partners.save(n);
        });
        if (username != null && !users.existsByUsername(username)) {
            userService.newUser(username, username, PWD, EnumSet.of(Role.SUPPLIER_PORTAL), p.getId(), false);
        }
        return suppliers.qualify(p.getId());
    }

    private Long wh() {
        return warehouses.findAll().stream().filter(w -> "WH-MAIN".equals(w.getCode())).findFirst().orElseThrow().getId();
    }

    private Long glycerin() {
        return items.findAll().stream().filter(i -> "RM-GLY-002".equals(i.getCode())).findFirst().orElseThrow().getId();
    }

    private Batch receive(String buyer, Long supplier, String qty) throws Exception {
        JsonNode po = body(call(buyer, "/api/purchase-orders", Map.of("supplierId", supplier, "expectedDate", time.today().toString(),
                "lines", List.of(Map.of("itemId", glycerin(), "qty", new BigDecimal(qty), "unitPrice", new BigDecimal("10"), "taxRate", BigDecimal.ZERO)))).andExpect(status().isOk()));
        JsonNode r = body(call(buyer, "/api/purchase-orders/" + po.get("id").asLong() + "/receipts", Map.of("lines", List.of(Map.of(
                "poLineId", po.get("lines").get(0).get("id").asLong(), "qty", new BigDecimal(qty), "extBatchNo", "EXT-" + System.nanoTime(), "warehouseId", wh())))).andExpect(status().isOk()));
        return batches.findByBatchNo(r.get("batchNos").get(0).asText()).orElseThrow();
    }

    private void release(Batch b) {
        Batch x = batches.findById(b.getId()).orElseThrow();
        x.setStatus(BatchStatus.RELEASED);
        batches.save(x);
    }

    private long approved(String buyer, Batch b, String qty, LocalDate replaceBy) throws Exception {
        Map<String, Object> req = new HashMap<>(Map.of("batchId", b.getId(), "warehouseId", wh(), "qty", new BigDecimal(qty), "reason", "来料破损"));
        if (replaceBy != null) {
            req.put("replaceGoods", true);
            req.put("replaceExpectedOn", replaceBy.toString());
        }
        long id = body(call(buyer, "/api/supplier-returns", req).andExpect(status().isOk())).get("id").asLong();
        call(login("qa1"), RETURNS + id + "/approve", Map.of("password", PWD)).andExpect(status().isOk());
        return id;
    }

    private Map<String, Object> goods(String qty, String lot) {
        return Map.of("qty", new BigDecimal(qty), "extBatchNo", lot, "warehouseId", wh());
    }

    private BigDecimal payable(String token, Long supplier) throws Exception {
        return read(token, "/api/statements/preview?supplierId=" + supplier + "&periodTo=" + time.today()).get("goodsAmount").decimalValue();
    }

    /** 物料需求里甘油的在途数量。 */
    private BigDecimal glycerinOnOrder(String token) throws Exception {
        Long cream = items.findAll().stream().filter(i -> "FG-CRM-002".equals(i.getCode())).findFirst().orElseThrow().getId();
        JsonNode rows = body(call(token, "/api/planning/materials", Map.of("lines", List.of(Map.of("fgItemId", cream, "qty", 1000)))).andExpect(status().isOk()));
        for (JsonNode m : rows) {
            if (m.get("itemId").asLong() == glycerin()) {
                return m.get("onOrder").decimalValue();
            }
        }
        throw new AssertionError("面霜的物料需求里没有甘油");
    }

    @Test
    void replacementComesInAsItsOwnBatchAndLeavesTheOrderAlone() throws Exception {
        Long s = supplier("SUP-RP-A", "rp_a");
        supplier("SUP-RP-B", "rp_b");
        String buyer = login("purchase1");
        LocalDate today = time.today();
        Batch bad = receive(buyer, s, "100");
        PurchaseOrder before = orders.findByPoNo(bad.getSourceNo()).orElseThrow();
        assertThat(before.getStatus()).isEqualTo(PoStatus.RECEIVED);

        // 选了换货要写期望日期，不能早于今天
        call(buyer, "/api/supplier-returns", Map.of("batchId", bad.getId(), "warehouseId", wh(), "qty", 40, "reason", "x", "replaceGoods", true)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("期望换货")));
        call(buyer, "/api/supplier-returns", Map.of("batchId", bad.getId(), "warehouseId", wh(), "qty", 40, "reason", "x", "replaceGoods", true,
                "replaceExpectedOn", today.minusDays(1).toString())).andExpect(status().isBadRequest());
        release(bad);
        BigDecimal onOrder = glycerinOnOrder(buyer);
        long id = approved(buyer, bad, "40", today.plusDays(7));
        assertThat(payable(buyer, s)).isEqualByComparingTo("600");
        // 换货算在途，补货建议不会再买一遍
        assertThat(glycerinOnOrder(buyer)).isEqualByComparingTo(onOrder.add(new BigDecimal("40")));

        // 供应商在门户回复；别家当不存在；有门户账号的采购不能代登记
        String sup = login("rp_a");
        assertThat(reminder.items(s)).hasSize(1);
        assertThat(read(sup, "/api/portal/supplier/returns").get(0).get("replacement").get("open").asBoolean()).isTrue();
        call(login("rp_b"), "/api/portal/supplier/returns/" + id + "/replacement", Map.of("promisedOn", today.plusDays(3).toString())).andExpect(status().isNotFound());
        call(buyer, RETURNS + id + "/replacement/reply", Map.of("promisedOn", today.plusDays(3).toString())).andExpect(status().isBadRequest());
        call(sup, "/api/portal/supplier/returns/" + id + "/replacement", Map.of("promisedOn", today.minusDays(1).toString())).andExpect(status().isBadRequest());
        call(sup, "/api/portal/supplier/returns/" + id + "/replacement", Map.of("promisedOn", today.plusDays(3).toString(), "shippedOn", today.toString())).andExpect(status().isBadRequest());
        call(sup, "/api/portal/supplier/returns/" + id + "/replacement", Map.of("promisedOn", today.plusDays(3).toString(), "shippedOn", today.toString(),
                "carrier", "顺丰", "trackingNo", "SF-RP-1")).andExpect(status().isOk()).andExpect(jsonPath("$.replacement.dueOn").value(today.plusDays(3).toString()));
        assertThat(reminder.items(s)).isEmpty();
        assertThat(read(buyer, "/api/dashboard").toString()).contains("换货已发出，待收货");

        // 在采购单里收货时提醒走换货；分两批换回，超过的不收
        PurchaseOrder po = orders.findByPoNo(bad.getSourceNo()).orElseThrow();
        assertThat(read(buyer, "/api/purchase-orders/" + po.getId() + "/receipt-warnings").toString()).contains("换货跟踪");
        call(login("viewer1"), RETURNS + id + "/replacement/receipts", goods("1", "X")).andExpect(status().isForbidden());
        String first = body(call(buyer, RETURNS + id + "/replacement/receipts", goods("15", "NEW-1")).andExpect(status().isOk())).get("batchNo").asText();
        call(buyer, RETURNS + id + "/replacement/receipts", goods("26", "NEW-2")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("还没换回的 25")));
        String second = body(call(buyer, RETURNS + id + "/replacement/receipts", goods("25", bad.getExtBatchNo())).andExpect(status().isOk())).get("batchNo").asText();
        call(buyer, RETURNS + id + "/replacement/receipts", goods("1", "NEW-3")).andExpect(status().isBadRequest());
        assertThat(read(buyer, RETURNS + "replacements").findValuesAsText("id")).doesNotContain(String.valueOf(id));
        // 批号和退回的一样，审计里留了提醒
        assertThat(read(login("qa1"), "/api/audit?q=" + second).toString()).contains("是不是把原来的货又发回来了");

        // 原采购单一个字都没变，准时率按第一次收货算
        PurchaseOrder after = orders.findByPoNo(bad.getSourceNo()).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(PoStatus.RECEIVED);
        assertThat(after.getLastReceivedOn()).isEqualTo(before.getLastReceivedOn());
        assertThat(read(buyer, "/api/purchase-orders/" + after.getId()).get("lines").get(0).get("receivedQty").decimalValue()).isEqualByComparingTo("100");

        // 换来的是待检的新批次，放行后按原单价结算，追溯看得到顶替谁
        Batch b1 = batches.findByBatchNo(first).orElseThrow();
        assertThat(b1.getStatus()).isEqualTo(BatchStatus.QUARANTINE);
        assertThat(b1.getSourceNo()).isEqualTo(bad.getSourceNo());
        assertThat(payable(buyer, s)).isEqualByComparingTo("600");
        release(b1);
        release(batches.findByBatchNo(second).orElseThrow());
        assertThat(payable(buyer, s)).isEqualByComparingTo("1000");
        assertThat(read(buyer, "/api/trace/" + first).get("source").get("replaces").asText()).contains(bad.getBatchNo());
        // 收货人和内部说明不给供应商看
        JsonNode mine = read(sup, "/api/portal/supplier/returns").get(0).get("replacement");
        assertThat(mine.get("batches").size()).isEqualTo(2);
        assertThat(mine.get("batches").get(0).get("receivedBy").isNull()).isTrue();
    }

    @Test
    void refundCanTurnIntoReplacementAndBack() throws Exception {
        Long s = supplier("SUP-RP-C", null);
        String buyer = login("purchase1");
        LocalDate today = time.today();
        Batch bad = receive(buyer, s, "50");
        release(bad);
        // 先结算，再退货：下一张冲减
        JsonNode st = body(call(buyer, "/api/statements", Map.of("supplierId", s, "periodTo", today.toString())).andExpect(status().isOk()));
        assertThat(st.get("totalAmount").decimalValue()).isEqualByComparingTo("500");
        long id = approved(buyer, bad, "20", null);
        assertThat(payable(buyer, s)).isEqualByComparingTo("-200");
        call(buyer, RETURNS + id + "/replacement/receipts", goods("20", "N")).andExpect(status().isBadRequest());
        call(login("qa1"), RETURNS + id + "/replacement", Map.of("expectedOn", today.toString())).andExpect(status().isForbidden());
        call(buyer, RETURNS + id + "/replacement", Map.of("expectedOn", today.plusDays(5).toString())).andExpect(status().isOk());
        call(buyer, RETURNS + id + "/replacement", Map.of("expectedOn", today.plusDays(5).toString())).andExpect(status().isBadRequest());
        // 没有门户账号的由采购登记回复
        call(buyer, RETURNS + id + "/replacement/reply", Map.of("promisedOn", today.plusDays(2).toString())).andExpect(status().isOk());

        // 换回来一部分，放行后和冲减相抵；剩下的不换了，货款不用动
        String no = body(call(buyer, RETURNS + id + "/replacement/receipts", goods("5", "N-1")).andExpect(status().isOk())).get("batchNo").asText();
        release(batches.findByBatchNo(no).orElseThrow());
        assertThat(payable(buyer, s)).isEqualByComparingTo("-150");

        SupplierReturn late = returns.findById(id).orElseThrow();
        late.setReplacePromisedOn(today.minusDays(1));
        returns.save(late);
        assertThat(read(buyer, "/api/dashboard").toString()).contains("换货到期没到");
        assertThat(read(buyer, RETURNS + "replacements").get(0).get("replacement").get("overdue").asBoolean()).isTrue();
        call(buyer, RETURNS + id + "/replacement/give-up", Map.of("reason", "")).andExpect(status().isBadRequest());
        call(buyer, RETURNS + id + "/replacement/give-up", Map.of("reason", "供应商停产")).andExpect(status().isOk())
                .andExpect(jsonPath("$.replacement.closeReason").value("供应商停产"));
        assertThat(read(buyer, "/api/dashboard").toString()).doesNotContain("换货到期没到");
        assertThat(payable(buyer, s)).isEqualByComparingTo("-150");
        call(buyer, RETURNS + id + "/replacement/receipts", goods("1", "N-2")).andExpect(status().isBadRequest());
        // 又谈好了，只换剩下的
        call(buyer, RETURNS + id + "/replacement", Map.of("expectedOn", today.plusDays(9).toString())).andExpect(status().isOk())
                .andExpect(jsonPath("$.replacement.left").value(15.0));
        mvc.perform(get("/api/reports/supplier-returns").header("Authorization", "Bearer " + buyer)).andExpect(status().isOk());
    }

    @Test
    void onlyOneOfTheConcurrentReceiptsGetsIn() throws Exception {
        Long s = supplier("SUP-RP-D", null);
        String buyer = login("purchase1");
        Batch bad = receive(buyer, s, "10");
        long id = approved(buyer, bad, "10", time.today());
        var pool = Executors.newFixedThreadPool(6);
        try {
            List<Callable<Integer>> jobs = java.util.stream.IntStream.range(0, 6).<Callable<Integer>>mapToObj(i ->
                    () -> call(buyer, RETURNS + id + "/replacement/receipts", goods("10", "C-" + i)).andReturn().getResponse().getStatus()).toList();
            List<Integer> codes = new java.util.ArrayList<>();
            for (Future<Integer> f : pool.invokeAll(jobs)) {
                codes.add(f.get());
            }
            assertThat(codes).filteredOn(c -> c == 200).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(returns.findById(id).orElseThrow().getReplacedQty()).isEqualByComparingTo("10");
        BigDecimal in = batches.findByPartnerIdAndSourceTypeOrderByIdDesc(s, com.cosmetic.scm.domain.SourceType.PO).stream().filter(b -> !b.getId().equals(bad.getId()))
                .flatMap(b -> stocks.findByBatchId(b.getId()).stream()).map(x -> x.getQty()).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(in).isEqualByComparingTo("10");
    }
}
