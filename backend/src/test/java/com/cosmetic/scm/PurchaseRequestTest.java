package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.master.WarehouseRepository;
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

/** 采购申请：提出、批准、转采购单、到货后自动结束；采购单没买成的自动回到待下单。 */
@Tag("mysql")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-purchase-request;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=20000")
class PurchaseRequestTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static final String URL = "/api/purchase-requests";
    private static final String PO = "/api/purchase-orders/";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        MySqlTestDb.register(registry, "scm_purchase_request");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired PartnerRepository partners;
    @Autowired ItemRepository items;
    @Autowired WarehouseRepository warehouses;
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

    private ResultActions change(String t, long id, Object body) throws Exception {
        return mvc.perform(put(URL + "/" + id).header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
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

    private Long material(String code) {
        Item i = new Item();
        i.setCode(code);
        i.setName(code + " 包材");
        i.setItemType(ItemType.PK);
        i.setUnit("个");
        return items.save(i).getId();
    }

    private Map<String, Object> request(int days, Object... itemQty) {
        List<Map<String, Object>> lines = new ArrayList<>();
        for (int i = 0; i < itemQty.length; i += 2) {
            lines.add(Map.of("itemId", itemQty[i], "qty", new BigDecimal((String) itemQty[i + 1])));
        }
        Map<String, Object> m = new HashMap<>();
        m.put("neededBy", time.today().plusDays(days).toString());
        m.put("reason", "试产备料");
        m.put("lines", lines);
        return m;
    }

    private JsonNode approved(String who, String buyer, Map<String, Object> request) throws Exception {
        long id = ok(who, URL, request).get("id").asLong();
        return ok(buyer, URL + "/" + id + "/decide", Map.of("approve", true));
    }

    private static Map<String, Object> buy(Long supplier, String qty, JsonNode... requestLines) {
        return Map.of("requestLineIds", java.util.Arrays.stream(requestLines).map(l -> l.get("id").asLong()).toList(), "supplierId", supplier, "qty", new BigDecimal(qty));
    }

    private static Map<String, Object> order(Object... lines) {
        return Map.of("lines", List.of(lines));
    }

    private JsonNode view(String t, JsonNode r) throws Exception {
        for (JsonNode x : read(t, URL)) {
            if (x.get("id").asLong() == r.get("id").asLong()) {
                return x;
            }
        }
        throw new AssertionError("列表里没有这张申请");
    }

    private void receive(String buyer, JsonNode po, int line, String qty) throws Exception {
        Long wh = warehouses.findAll().stream().filter(w -> "WH-MAIN".equals(w.getCode())).findFirst().orElseThrow().getId();
        ok(buyer, PO + po.get("id").asLong() + "/receipts", Map.of("lines", List.of(Map.of("poLineId", po.get("lines").get(line).get("id").asLong(),
                "qty", new BigDecimal(qty), "extBatchNo", "EXT-" + System.nanoTime(), "warehouseId", wh))));
    }

    private static void line(JsonNode r, int i, String ordered, String received, String remaining) {
        JsonNode l = r.get("lines").get(i);
        assertThat(l.get("ordered").decimalValue()).as("已下单").isEqualByComparingTo(ordered);
        assertThat(l.get("received").decimalValue()).as("已到货").isEqualByComparingTo(received);
        assertThat(l.get("remaining").decimalValue()).as("未下单").isEqualByComparingTo(remaining);
    }

    private BigDecimal now(String t, Long item, String field) throws Exception {
        return read(t, "/api/planning/materials-now?itemIds=" + item).get(0).get(field).decimalValue();
    }

    @Test
    void fromRequestToGoods() throws Exception {
        String prod = login("prod1");
        String buyer = login("purchase1");
        Long s1 = supplier("SUP-PR-A");
        Long s2 = supplier("SUP-PR-B");
        Long bottle = material("PK-PR-A");
        Long box = material("PK-PR-B");

        // 销售、只读看不到；财务不能提
        for (String u : List.of("sales1", "viewer1")) {
            mvc.perform(get(URL).header("Authorization", "Bearer " + login(u))).andExpect(status().isForbidden());
            mvc.perform(get("/api/reports/purchase-requests").header("Authorization", "Bearer " + login(u))).andExpect(status().isForbidden());
        }
        call(login("finance1"), URL, request(10, bottle, "100")).andExpect(status().isForbidden());
        refused(prod, URL, request(-1, bottle, "100"), "需要日期不能早于今天");
        refused(prod, URL, request(5, bottle, "100", bottle, "1"), "重复");
        Long fg = items.findAll().stream().filter(i -> i.getItemType() == ItemType.FG).findFirst().orElseThrow().getId();
        call(prod, URL, request(5, fg, "1")).andExpect(status().isBadRequest());

        JsonNode a = ok(prod, URL, request(10, bottle, "100", box, "50"));
        String no = a.get("requestNo").asText();
        assertThat(no).startsWith("QG");
        assertThat(read(buyer, "/api/dashboard").toString()).contains("PURCHASE_REQUEST_APPROVE", no);
        assertThat(now(buyer, bottle, "requested")).isEqualByComparingTo("100");

        // 退回，别人不能改，申请人改好重新提交
        String url = URL + "/" + a.get("id").asLong();
        call(prod, url + "/decide", Map.of("approve", true)).andExpect(status().isForbidden());
        refused(buyer, url + "/decide", Map.of("approve", false), "请写明原因");
        ok(buyer, url + "/decide", Map.of("approve", false, "note", "瓶子数量多了"));
        assertThat(now(buyer, bottle, "requested")).isEqualByComparingTo("0");
        assertThat(read(prod, "/api/dashboard").toString()).contains("PURCHASE_REQUEST_RETURNED", "瓶子数量多了");
        change(login("qa1"), a.get("id").asLong(), request(10, bottle, "80", box, "50")).andExpect(status().isBadRequest());
        a = body(change(prod, a.get("id").asLong(), request(10, bottle, "80", box, "50")).andExpect(status().isOk()));
        assertThat(a.get("status").asText()).isEqualTo("PENDING");
        a = ok(buyer, url + "/decide", Map.of("approve", true));
        assertThat(a.get("statusLabel").asText()).isEqualTo("待下单");
        change(prod, a.get("id").asLong(), request(10, bottle, "90")).andExpect(status().isBadRequest());

        // 另一张同样要瓶子的，互相提示；合并下单，按供应商分成两张
        JsonNode b = approved(login("qa1"), buyer, request(3, bottle, "30"));
        assertThat(view(buyer, a).get("lines").get(0).get("also").toString()).contains(b.get("requestNo").asText());
        refused(buyer, URL + "/order", order(buy(s1, "10", a.get("lines").get(0), a.get("lines").get(1))), "同一种物料");
        refused(buyer, URL + "/order", order(buy(s1, "10", a.get("lines").get(0)), buy(s2, "10", a.get("lines").get(0))), "选了两次");
        call(prod, URL + "/order", order(buy(s1, "10", a.get("lines").get(0)))).andExpect(status().isForbidden());
        JsonNode pos = ok(buyer, URL + "/order", order(buy(s1, "100", a.get("lines").get(0), b.get("lines").get(0)), buy(s2, "60", a.get("lines").get(1))));
        assertThat(pos).hasSize(2);
        assertThat(pos.get(0).get("requestNos").toString()).contains(no, b.get("requestNo").asText());
        // 急用的先满足：b 要 30，a 分到 70，还差 10；盒子多订的 10 个不算在申请上
        line(view(buyer, b), 0, "30", "0", "0");
        a = view(buyer, a);
        line(a, 0, "70", "0", "10");
        line(a, 1, "50", "0", "0");
        assertThat(a.get("statusLabel").asText()).isEqualTo("部分已下单");
        assertThat(now(buyer, bottle, "requested")).isEqualByComparingTo("10");
        assertThat(now(buyer, bottle, "onOrder")).isEqualByComparingTo("100");
        refused(buyer, URL + "/order", order(buy(s2, "60", a.get("lines").get(1))), "已经下过单");
        refused(prod, url + "/withdraw", Map.of("reason", "不要了"), "已经下单");

        // 收 90：先算先关联的 a 还是 b 由下单时的先后定；再下 10 个，全部到齐后自动结束
        JsonNode rest = ok(buyer, URL + "/order", order(buy(s1, "10", a.get("lines").get(0)))).get(0);
        receive(buyer, pos.get(0), 0, "100");
        assertThat(view(buyer, b).get("status").asText()).isEqualTo("DONE");
        receive(buyer, pos.get(1), 0, "60");
        assertThat(view(buyer, a).get("statusLabel").asText()).isEqualTo("已下单待到货");
        receive(buyer, rest, 0, "10");
        a = view(buyer, a);
        assertThat(a.get("status").asText()).isEqualTo("DONE");
        line(a, 0, "80", "80", "0");
        mvc.perform(get("/api/reports/purchase-requests").header("Authorization", "Bearer " + prod)).andExpect(status().isOk());
        assertThat(read(login("admin"), "/api/audit?q=" + no).toString()).contains("提交采购申请", "退回采购申请", "重新提交采购申请", "批准采购申请", "采购申请转采购单");
    }

    @Test
    void anOrderThatFallsThroughReopensTheRequest() throws Exception {
        String prod = login("prod1");
        String buyer = login("purchase1");
        Long s = supplier("SUP-PR-C");
        Long item = material("PK-PR-C");
        JsonNode r = approved(prod, buyer, request(5, item, "100"));
        String url = URL + "/" + r.get("id").asLong();
        JsonNode po = ok(buyer, URL + "/order", order(buy(s, "100", r.get("lines").get(0)))).get(0);
        assertThat(view(buyer, r).get("statusLabel").asText()).isEqualTo("已下单待到货");
        assertThat(read(buyer, "/api/dashboard").toString()).doesNotContain(r.get("requestNo").asText());
        refused(buyer, url + "/close", Map.of("reason", "不买了"), "已经全部下单");

        // 采购单取消，申请回到待下单，总览又提醒
        ok(buyer, PO + po.get("id").asLong() + "/close", Map.of("reason", "供应商没货"));
        r = view(buyer, r);
        assertThat(r.get("statusLabel").asText()).isEqualTo("待下单");
        line(r, 0, "0", "0", "100");
        assertThat(read(buyer, "/api/dashboard").toString()).contains("PURCHASE_REQUEST_ORDER", r.get("requestNo").asText());

        // 部分收货后关闭采购单，只算收到的；剩下的不买了就关闭
        po = ok(buyer, URL + "/order", order(buy(s, "100", r.get("lines").get(0)))).get(0);
        receive(buyer, po, 0, "40");
        ok(buyer, PO + po.get("id").asLong() + "/close", Map.of("reason", "剩下的不要"));
        line(view(buyer, r), 0, "40", "40", "60");
        r = ok(buyer, url + "/close", Map.of("reason", "改用库存"));
        assertThat(r.get("statusLabel").asText()).isEqualTo("已关闭");
        assertThat(now(buyer, item, "requested")).isEqualByComparingTo("0");
        refused(buyer, URL + "/order", order(buy(s, "60", r.get("lines").get(0))), "不能下单");
    }

    @Test
    void anExistingOrderCanBeLinked() throws Exception {
        String prod = login("prod1");
        String buyer = login("purchase1");
        Long s = supplier("SUP-PR-D");
        Long item = material("PK-PR-D");
        JsonNode po = ok(buyer, "/api/purchase-orders", Map.of("supplierId", s, "lines", List.of(Map.of("itemId", item, "qty", 50))));
        JsonNode r = ok(prod, URL, request(5, item, "40"));
        JsonNode r2 = ok(prod, URL, request(5, item, "40"));
        String url = URL + "/" + r.get("id").asLong();
        JsonNode option = read(buyer, url + "/link-options").get(0);
        assertThat(option.get("poNo").asText()).isEqualTo(po.get("poNo").asText());
        long poLine = option.get("poLineId").asLong();
        long line = r.get("lines").get(0).get("id").asLong();
        refused(buyer, url + "/links", Map.of("requestLineId", line, "poLineId", poLine, "qty", 41), "还没下单的只有 40");
        // 没批准的由关联的人一并批准；单子上剩 10 能给另一张
        receive(buyer, po, 0, "50");
        r = ok(buyer, url + "/links", Map.of("requestLineId", line, "poLineId", poLine, "qty", 40));
        assertThat(r.get("status").asText()).isEqualTo("DONE");
        assertThat(r.get("decidedBy").asText()).isEqualTo("purchase1");
        refused(buyer, URL + "/" + r2.get("id").asLong() + "/links", Map.of("requestLineId", r2.get("lines").get(0).get("id").asLong(), "poLineId", poLine, "qty", 11), "能关联的只有 10");
    }

    @Test
    void nobodyApprovesTheirOwn() throws Exception {
        String buyer = login("purchase1");
        Long s = supplier("SUP-PR-E");
        JsonNode r = ok(buyer, URL, request(5, material("PK-PR-E"), "10"));
        String url = URL + "/" + r.get("id").asLong();
        refused(buyer, url + "/decide", Map.of("approve", true), "另一位采购或管理员批准");
        refused(buyer, URL + "/order", order(buy(s, "10", r.get("lines").get(0))), "另一位采购或管理员批准");
        String admin = login("admin");
        refused(admin, url + "/withdraw", Map.of("reason", "x"), "只有申请人");
        ok(admin, url + "/decide", Map.of("approve", true));
        // 批准后还没下单的，申请人可以撤回
        assertThat(ok(buyer, url + "/withdraw", Map.of("reason", "不要了")).get("status").asText()).isEqualTo("CANCELLED");
    }

    @Test
    void aRequestIsOrderedOnce() throws Exception {
        String prod = login("prod1");
        String buyer = login("purchase1");
        Long s = supplier("SUP-PR-RACE");
        Long item = material("PK-PR-RACE");
        // 6 个人同时下单，只成一张
        JsonNode r = ok(prod, URL, request(5, item, "10"));
        assertThat(race(i -> call(buyer, URL + "/order", order(buy(s, "10", r.get("lines").get(0)))).andReturn().getResponse().getStatus())).isEqualTo(1);
        // 一边撤回一边下单，只成一个
        for (int round = 0; round < 4; round++) {
            JsonNode x = ok(prod, URL, request(5, item, "10"));
            assertThat(race(i -> (i % 2 == 0 ? call(buyer, URL + "/order", order(buy(s, "10", x.get("lines").get(0))))
                    : call(prod, URL + "/" + x.get("id").asLong() + "/withdraw", Map.of("reason", "不要了"))).andReturn().getResponse().getStatus())).isEqualTo(1);
            JsonNode after = view(buyer, x);
            assertThat(after.get("lines").get(0).get("orders").size()).isEqualTo("CANCELLED".equals(after.get("status").asText()) ? 0 : 1);
        }
        // 两张申请同时关联同一采购行，加起来不超过它的数量
        JsonNode po = ok(buyer, "/api/purchase-orders", Map.of("supplierId", s, "lines", List.of(Map.of("itemId", item, "qty", 10))));
        long poLine = po.get("lines").get(0).get("id").asLong();
        List<JsonNode> many = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            many.add(ok(prod, URL, request(5, item, "10")));
        }
        assertThat(race(i -> call(buyer, URL + "/" + many.get(i).get("id").asLong() + "/links",
                Map.of("requestLineId", many.get(i).get("lines").get(0).get("id").asLong(), "poLineId", poLine, "qty", 10)).andReturn().getResponse().getStatus())).isEqualTo(1);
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
