package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.security.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 配方成本试算：取价顺序、按含量换算、和生效配方比较，以及协议价和采购价不给没有价格权限的岗位。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-formula-cost;MODE=MySQL;DB_CLOSE_DELAY=-1")
class FormulaCostApiTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static final String URL = "/api/plm/formula-cost";

    @Autowired PlmSteps plm;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;
    @Autowired PartnerRepository partners;
    @Autowired UserRepository users;
    @Autowired MfgOrderRepository orders;

    private String login(String u, String p) throws Exception {
        return ok(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", u, "password", p))))).get("token").asText();
    }

    private ResultActions call(String token, String url, Object body) throws Exception {
        return mvc.perform(post(url).header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private JsonNode ok(ResultActions r) throws Exception {
        return json.readTree(r.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private long item(String token, String code, String type, String unit, Object... more) throws Exception {
        Map<String, Object> m = new HashMap<>(Map.of("code", code, "name", code, "itemType", type, "unit", unit, "banned", false, "active", true, "shelfMonths", 24));
        for (int i = 0; i < more.length; i += 2) {
            m.put((String) more[i], more[i + 1]);
        }
        return ok(call(token, "/api/items", m)).get("id").asLong();
    }

    private long supplier(String code, boolean qualified) {
        Partner p = new Partner();
        p.setCode(code);
        p.setName(code);
        p.setKind(PartnerKind.SUPPLIER);
        p.setQualified(qualified);
        return partners.save(p).getId();
    }

    private void agree(String buyer, long supplier, long item, String price, LocalDate from, LocalDate to) throws Exception {
        Map<String, Object> m = new HashMap<>(Map.of("supplierId", supplier, "itemId", item, "unitPrice", new BigDecimal(price), "validFrom", from.toString()));
        m.put("validTo", to == null ? null : to.toString());
        ok(call(buyer, "/api/supplier-prices", m));
    }

    private static Map<String, Object> qty(long item, String qty) {
        return new HashMap<>(Map.of("itemId", item, "qtyPer", new BigDecimal(qty)));
    }

    private static void money(JsonNode n, String expected) {
        assertThat(n.decimalValue()).isEqualByComparingTo(expected);
    }

    @Test
    void pricesTheFormulaWhileItIsBeingDeveloped() throws Exception {
        String admin = login("admin", "Admin@123456");
        String buyer = login("purchase1", PWD);
        LocalDate today = time.today();
        long std = item(admin, "FC-RM-STD", "RM", "kg", "stdCost", 100);
        long fresh = item(admin, "FC-RM-NEW", "RM", "kg");
        long none = item(admin, "FC-RM-NONE", "RM", "kg");
        long litre = item(admin, "FC-RM-L", "RM", "L", "stdCost", 8);
        long bottle = item(admin, "FC-PK", "PK", "个", "stdCost", new BigDecimal("1.5"));
        long fg = item(admin, "FC-FG", "FG", "瓶", "netG", 50, "filingNo", "备案FC");
        // 协议价：同一家取最新生效的，几家取最低；过期、还没生效和不合格供应商的都不算
        long a = supplier("FC-SUP-A", true);
        long b = supplier("FC-SUP-B", true);
        long bad = supplier("FC-SUP-BAD", false);
        agree(buyer, a, fresh, "300", today.minusDays(60), null);
        agree(buyer, a, fresh, "420", today.minusDays(5), null);
        agree(buyer, b, fresh, "400", today.minusDays(5), null);
        agree(buyer, b, fresh, "350", today.plusDays(5), null);
        agree(buyer, a, std, "90", today.minusDays(5), null);
        agree(buyer, a, bottle, "1.1", today.minusDays(60), today.minusDays(1));
        agree(buyer, bad, fresh, "1", today.minusDays(5), null);

        // 还没建成品，按含量填：50 g × 2% = 0.001 kg × 400 = 0.4；50 g × 10% = 0.005 kg × 100 = 0.5；瓶 1.5
        List<Map<String, Object>> lines = List.of(Map.of("itemId", fresh, "contentPct", 2), Map.of("itemId", std, "contentPct", 10), qty(bottle, "1"));
        JsonNode r = ok(call(admin, URL, Map.of("netG", 50, "lines", lines, "lossPct", 10, "processingFee", 1)));
        money(r.get("lines").get(0).get("qtyPer"), "0.001");
        assertThat(r.get("lines").get(0).get("source").asText()).isEqualTo("AGREEMENT");
        assertThat(r.get("lines").get(0).get("sourceDetail").asText()).isEqualTo("FC-SUP-B");
        assertThat(r.get("lines").get(1).get("source").asText()).isEqualTo("STANDARD");
        money(r.get("rawCost"), "0.9");
        money(r.get("materialCost"), "2.4");
        money(r.get("totalCost"), "3.64");
        money(r.get("rawPerKg"), "18");
        money(r.get("rawContentPct"), "12");
        assertThat(r.get("complete").asBoolean()).isTrue();
        // 按采购行情：有协议价的先用协议价，瓶子的协议价过期了，还用标准成本
        JsonNode market = ok(call(admin, URL, Map.of("netG", 50, "lines", lines, "basis", "PURCHASE")));
        assertThat(market.get("lines").get(1).get("source").asText()).isEqualTo("AGREEMENT");
        assertThat(market.get("lines").get(2).get("source").asText()).isEqualTo("STANDARD");
        money(market.get("materialCost"), "2.35");

        // 没有任何价格的不当成 0，手填后才完整；非质量单位不能按含量换算，按用量可以算
        JsonNode gap = ok(call(admin, URL, Map.of("netG", 50, "lines", List.of(qty(none, "0.002"), Map.of("itemId", litre, "contentPct", 5), qty(bottle, "1")))));
        assertThat(gap.get("complete").asBoolean()).isFalse();
        assertThat(gap.get("lines").get(0).get("problem").asText()).contains("手填单价");
        assertThat(gap.get("lines").get(1).get("problem").asText()).contains("改填每件用量");
        money(gap.get("totalCost"), "1.5");
        Map<String, Object> quoted = qty(none, "0.002");
        quoted.put("quotePrice", 50);
        JsonNode full = ok(call(admin, URL, Map.of("lines", List.of(quoted, qty(litre, "0.01")))));
        assertThat(full.get("complete").asBoolean()).isTrue();
        assertThat(full.get("lines").get(0).get("source").asText()).isEqualTo("QUOTE");
        money(full.get("totalCost"), "0.18");

        // 和生效配方比，口径和 BOM 卡片的物料成本一致
        Map<String, Object> bom = Map.of("lines", List.of(Map.of("itemId", std, "qtyPer", new BigDecimal("0.005"), "supplyMode", "BRAND"), Map.of("itemId", bottle, "qtyPer", 1, "supplyMode", "BRAND")));
        ok(mvc.perform(put("/api/boms/" + fg).header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(bom))));
        plm.approveFirst();
        JsonNode diff = ok(call(admin, URL, Map.of("fgItemId", fg, "netG", 9999, "lines", lines)));
        money(diff.get("netG"), "50");
        money(diff.get("currentMaterialCost"), "2");
        money(diff.get("materialDelta"), "0.4");
        JsonNode card = ok(mvc.perform(get("/api/boms/" + fg).header("Authorization", "Bearer " + admin)));
        assertThat(card.get("materialCost").decimalValue()).isEqualByComparingTo(diff.get("currentMaterialCost").decimalValue());

        // 最近一张委托单的加工费，供填入
        MfgOrder mo = orders.findAllByOrderByIdDesc().stream().filter(m -> m.getMoType() == MoType.OEM && m.getStatus() != MoStatus.CANCELLED).findFirst().orElseThrow();
        mo.setProcessingUnitFee(new BigDecimal("1.23"));
        orders.save(mo);
        Map<String, Object> demo = Map.of("fgItemId", mo.getFgItemId(), "lines", lines);
        money(ok(call(admin, URL, demo)).get("lastProcessingFee"), "1.23");

        // 填错的说清楚
        call(admin, URL, Map.of("lines", List.of(Map.of("itemId", std)))).andExpect(status().isBadRequest());
        call(admin, URL, Map.of("lines", List.of(qty(fg, "1")))).andExpect(status().isBadRequest());
        call(admin, URL, Map.of("lines", List.of())).andExpect(status().isBadRequest());

        // 没有价格权限的配方岗位：只有标准成本，看不出有没有采购侧价格
        var md = users.findByUsername("qa1").orElseThrow();
        md.setRoles(java.util.EnumSet.of(Role.MASTER_DATA));
        users.save(md);
        String dev = login("qa1", PWD);
        String text = call(dev, URL, Map.of("fgItemId", fg, "lines", lines)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode hidden = json.readTree(text);
        assertThat(hidden.get("lines").get(0).get("unitPrice").isNull()).isTrue();
        assertThat(hidden.get("lines").get(0).get("problem").asText()).startsWith("没有标准成本，");
        assertThat(text).doesNotContain("FC-SUP", "400", "协议价", "采购价");
        assertThat(ok(call(dev, URL, demo)).get("lastProcessingFee").isNull()).isTrue();
        call(dev, URL, Map.of("basis", "PURCHASE", "lines", lines)).andExpect(status().isForbidden());
        // 销售和只读账号看不到配方，也不能用试算反推
        for (String u : List.of("sales1", "viewer1")) {
            call(login(u, PWD), URL, Map.of("fgItemId", fg, "lines", lines)).andExpect(status().isForbidden());
        }
    }
}
