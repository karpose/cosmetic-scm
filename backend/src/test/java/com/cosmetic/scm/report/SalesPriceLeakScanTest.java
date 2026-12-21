package com.cosmetic.scm.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.master.WarehouseRepository;
import com.cosmetic.scm.security.Capability;
import com.cosmetic.scm.security.UserRepository;
import com.cosmetic.scm.security.UserService;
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
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * 销售侧的单价、客户协议价和客户应收只给 {@link Capability#VIEW_SALES_PRICE}（管理员、销售、财务）。
 * 和采购侧的 {@code SourcingSettlementTest.pricesAndAmountsDoNotLeakToOtherInternalRoles} 一样不靠记性列接口：
 * 走一遍协议价、出库、应收对账、开票和审批，用不会重复的数字当记号，再用没有这项能力的每种内部岗位把
 * 所有 GET 接口和全部导出报表扫一遍。带路径参数的接口按参数名代入这次造出来的单据。新加的接口和报表自动被扫到。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-sales-price-leak;MODE=MySQL;DB_CLOSE_DELAY=-1")
class SalesPriceLeakScanTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static final Pattern PATH_VAR = Pattern.compile("\\{([^}/]+)}");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired PartnerRepository partners;
    @Autowired ItemRepository items;
    @Autowired WarehouseRepository warehouses;
    @Autowired UserRepository users;
    @Autowired UserService userService;
    @Autowired TimeProvider time;
    @Autowired ReportService reports;
    @Autowired RequestMappingHandlerMapping mappings;

    private LocalDate d(int n) {
        return time.today().plusDays(n);
    }

    private String login(String u) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", u, "password", PWD))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("token").asText();
    }

    private ResultActions call(String token, String url, Object body) throws Exception {
        return mvc.perform(post(url).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static String readable(byte[] body) throws java.io.IOException {
        if (body.length > 4 && body[0] == 'P' && body[1] == 'K') {
            StringBuilder out = new StringBuilder();
            try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(body))) {
                while (z.getNextEntry() != null) {
                    out.append(new String(z.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
            return out.toString();
        }
        return new String(body, StandardCharsets.UTF_8);
    }

    private void internalUser(String username, Role role) {
        if (!users.existsByUsername(username)) {
            userService.newUser(username, username, PWD, EnumSet.of(role), null, false);
        }
    }

    @Test
    void salesPricesAndReceivablesDoNotLeakToRolesWithoutTheCapability() throws Exception {
        Partner customer = partners.findByCode("CUS-LEAK").orElseGet(() -> {
            Partner p = new Partner();
            p.setCode("CUS-LEAK");
            p.setName("销售价格扫描客户");
            p.setKind(PartnerKind.CUSTOMER);
            p.setMinShelfPct(0);
            p.setDefaultTaxRate(new BigDecimal("13.00"));
            return partners.save(p);
        });
        Item fg = items.findAll().stream().filter(i -> i.getItemType() == ItemType.FG).findFirst().orElseThrow();
        long whId = warehouses.findAll().stream().filter(w -> "WH-MAIN".equals(w.getCode())).findFirst().orElseThrow().getId();
        String sales = login("sales1");
        String fin = login("finance1");

        // 协议价 6823.47：第一张出库单不填单价，自动带入协议价，3 件 = 20470.41
        body(call(sales, "/api/customer-prices", Map.of("customerId", customer.getId(), "itemId", fg.getId(),
                "unitPrice", new BigDecimal("6823.47"), "note", "价格扫描")).andExpect(status().isOk()));
        JsonNode so1 = body(call(sales, "/api/sales-orders", Map.of("customerId", customer.getId(), "warehouseId", whId,
                "lines", List.of(Map.of("itemId", fg.getId(), "qty", 3)))).andExpect(status().isOk()));
        assertThat(so1.get("lines").get(0).get("unitPrice").decimalValue()).isEqualByComparingTo("6823.47");
        // 第二张手填单价 5917.38，2 件 = 11834.76
        JsonNode so2 = body(call(sales, "/api/sales-orders", Map.of("customerId", customer.getId(), "warehouseId", whId,
                "lines", List.of(Map.of("itemId", fg.getId(), "qty", 2, "unitPrice", new BigDecimal("5917.38"))))).andExpect(status().isOk()));
        assertThat(so2.get("lines").get(0).get("unitPrice").decimalValue()).isEqualByComparingTo("5917.38");

        JsonNode ar = body(call(sales, "/api/ar-statements", Map.of("customerId", customer.getId(), "periodTo", d(0).toString()))
                .andExpect(status().isOk()));
        long arId = ar.get("id").asLong();
        String total = ar.get("totalAmount").decimalValue().setScale(2).toPlainString();
        String tax = ar.get("taxAmount").decimalValue().setScale(2).toPlainString();
        assertThat(total).isEqualTo("32305.17");
        call(fin, "/api/ar-statements/" + arId + "/invoice", Map.of("invoiceNo", "LEAK-AR-1", "invoiceDate", d(0).toString()))
                .andExpect(status().isOk());
        call(fin, "/api/ar-statements/" + arId + "/approve", Map.of("password", PWD)).andExpect(status().isOk());

        List<String> markers = List.of("6823.47", "5917.38", "20470.41", "11834.76", total, tax);

        // 带路径参数的接口按参数名代入这次的单据；没有对应值的跳过
        String batchNo = so1.path("allocations").path(0).path("batchNo").asText(null);
        Map<String, List<String>> values = new LinkedHashMap<>();
        values.put("id", List.of(so1.get("id").asText(), so2.get("id").asText(), String.valueOf(arId), String.valueOf(customer.getId())));
        values.put("customerId", List.of(String.valueOf(customer.getId())));
        values.put("partnerId", List.of(String.valueOf(customer.getId())));
        values.put("itemId", List.of(String.valueOf(fg.getId())));
        values.put("soId", List.of(so1.get("id").asText()));
        values.put("statementId", List.of(String.valueOf(arId)));
        if (batchNo != null) {
            values.put("batchNo", List.of(batchNo));
        }

        Set<String> urls = new LinkedHashSet<>();
        mappings.getHandlerMethods().forEach((info, h) -> {
            if (!info.getMethodsCondition().getMethods().contains(RequestMethod.GET)) {
                return;
            }
            for (String p : info.getPatternValues()) {
                if (!p.startsWith("/api/") || p.startsWith("/api/portal") || p.startsWith("/api/integration")
                        || p.startsWith("/api/public") || p.startsWith("/api/reports/")) {
                    continue;
                }
                urls.addAll(expand(p, values));
            }
        });
        for (String key : reports.registeredReportKeys()) {
            urls.add("/api/reports/" + key + "?from=" + d(-1) + "&to=" + d(1));
        }
        urls.add("/api/audit?limit=300");
        if (batchNo != null) {
            urls.add("/api/trace/" + batchNo);
        }
        assertThat(urls.size()).isGreaterThan(100);

        // 有这项能力的岗位确实看得到，扫描才有意义
        String seen = readable(mvc.perform(get("/api/reports/ar-statements").header("Authorization", "Bearer " + fin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertThat(seen).contains(total);

        internalUser("wh_leak", Role.WAREHOUSE);
        internalUser("md_leak", Role.MASTER_DATA);
        List<String> denied = new ArrayList<>();
        for (Role r : Role.values()) {
            if (!Capability.VIEW_SALES_PRICE.roles().contains("ROLE_" + r.name()) && !r.name().endsWith("PORTAL") && r != Role.DEALER) {
                denied.add(r.name());
            }
        }
        Map<String, String> accounts = Map.of("viewer1", "VIEWER", "qa1", "QA", "qso1", "QSO", "prod1", "PRODUCTION",
                "purchase1", "PURCHASE", "wh_leak", "WAREHOUSE", "md_leak", "MASTER_DATA");
        // 没有销售价格能力的内部岗位每种都要有账号参与扫描
        assertThat(accounts.values()).containsExactlyInAnyOrderElementsOf(denied);

        List<String> leaks = new ArrayList<>();
        int scanned = 0;
        for (String u : accounts.keySet()) {
            String token = login(u);
            for (String url : urls) {
                var r = mvc.perform(get(url).header("Authorization", "Bearer " + token)).andReturn().getResponse();
                if (r.getStatus() != 200) {
                    continue;
                }
                scanned++;
                String text = readable(r.getContentAsByteArray());
                for (String m : markers) {
                    if (text.contains(m)) {
                        leaks.add(u + " " + url + " 含 " + m);
                    }
                }
            }
        }
        assertThat(scanned).isGreaterThan(300);
        assertThat(leaks).isEmpty();
    }

    /** 把模式里的路径参数换成候选值；有参数没有候选值的不扫。 */
    private static List<String> expand(String pattern, Map<String, List<String>> values) {
        List<String> out = new ArrayList<>();
        out.add(pattern);
        Matcher m = PATH_VAR.matcher(pattern);
        while (m.find()) {
            String token = m.group(0);
            String name = m.group(1).split(":")[0];
            List<String> cands = values.get(name);
            if (cands == null) {
                return List.of();
            }
            List<String> next = new ArrayList<>();
            for (String u : out) {
                for (String c : cands) {
                    next.add(u.replace(token, c));
                }
            }
            out = next;
        }
        return out;
    }
}
