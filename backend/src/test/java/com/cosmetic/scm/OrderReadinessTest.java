package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.FilingType;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.plm.ProductFiling;
import com.cosmetic.scm.plm.ProductFilingRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 投产准备、特殊化妆品注册后才能生产、总览“我的待办”。会改备案和许可证，用单独的库，每个用例结束前改回来。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-order-readiness;MODE=MySQL;DB_CLOSE_DELAY=-1")
class OrderReadinessTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;
    @Autowired ProductFilingRepository filings;
    @Autowired PartnerRepository partners;

    private String prod;
    private long factory;
    private long serum;

    @BeforeEach
    void ids() throws Exception {
        prod = login("prod1");
        factory = idOf("/api/partners", "OEM-A3");
        serum = idOf("/api/items", "FG-SER-001");
    }

    private String login(String u) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", u, "password", u.equals("admin") ? "Admin@123456" : DemoDataLoader.DEMO_PASSWORD))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("token").asText();
    }

    private ResultActions call(String t, String url, Object body) throws Exception {
        return mvc.perform(post(url).header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private JsonNode ok(ResultActions r) throws Exception {
        return json.readTree(r.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode read(String t, String url) throws Exception {
        return ok(mvc.perform(get(url).header("Authorization", "Bearer " + t)));
    }

    private long idOf(String url, String code) throws Exception {
        for (JsonNode n : read(prod, url)) {
            if (code.equals(n.get("code").asText())) {
                return n.get("id").asLong();
            }
        }
        throw new AssertionError(code);
    }

    private static JsonNode check(JsonNode view, String key) {
        for (JsonNode c : view.get("checks")) {
            if (key.equals(c.get("key").asText())) {
                return c;
            }
        }
        throw new AssertionError(key + " 不在 " + view);
    }

    private JsonNode preview() throws Exception {
        return read(prod, "/api/mfg-orders/readiness?factoryId=" + factory + "&fgItemId=" + serum);
    }

    private Map<String, Object> order() {
        return Map.of("factoryId", factory, "fgItemId", serum, "plannedQty", 10, "plannedDate", time.today().plusDays(5).toString());
    }

    private ProductFiling special(FilingStatus status, LocalDate expiry) {
        ProductFiling last = filings.findAll().stream().filter(f -> f.getFgItemId().equals(serum)).findFirst().orElseThrow();
        ProductFiling f = new ProductFiling();
        f.setFgItemId(serum);
        f.setFormulaVersionId(last.getFormulaVersionId());
        f.setFilingType(FilingType.SPECIAL);
        f.setApplyKind(last.getApplyKind());
        f.setStatus(status);
        f.setFilingNo(status == FilingStatus.FILED ? "国妆特字20260001" : null);
        f.setExpiryDate(expiry);
        f.setCreatedBy("qa1");
        f.setCreatedAt(time.now());
        return filings.save(f);
    }

    @Test
    void readinessListsEveryPrerequisiteBeforeTheOrderIsPlaced() throws Exception {
        JsonNode v = preview();
        assertThat(v.get("gate").isNull()).as(v.toString()).isTrue();
        for (String key : List.of("FACTORY", "FILING", "CONTRACT", "CONSISTENCY", "SPEC_ACK", "LABEL", "FACTORY_TEST", "DOCS", "OEM_QSO", "SUPERVISION")) {
            JsonNode c = check(v, key);
            // 没准备好的都要说清由谁、到哪里处理
            if (!c.get("ok").asBoolean()) {
                assertThat(c.get("owner").asText()).as(key).isNotBlank();
                assertThat(c.get("route").asText()).as(key).startsWith("/");
                assertThat(c.get("gateLabel").asText()).isEqualTo("提醒");
            }
        }
        assertThat(check(v, "FILING").get("ok").asBoolean()).isTrue();
        assertThat(check(v, "SPEC_ACK").get("detail").asText()).contains("待");

        JsonNode open = read(prod, "/api/mfg-orders/readiness/open");
        assertThat(open.size()).isPositive();
        for (JsonNode m : open) {
            assertThat(m.get("status").asText()).isIn("PLANNED", "ISSUED");
        }
        long id = open.get(0).get("moId").asLong();
        assertThat(read(prod, "/api/mfg-orders/" + id + "/readiness").get("openCount")).isEqualTo(open.get(0).get("openCount"));

        mvc.perform(get("/api/mfg-orders/readiness?factoryId=" + idOf("/api/partners", "SUP-HC") + "&fgItemId=" + serum).header("Authorization", "Bearer " + prod))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("不是生产方")));
        mvc.perform(get("/api/mfg-orders/readiness/open").header("Authorization", "Bearer " + login("oem1"))).andExpect(status().isForbidden());
    }

    /** 化妆品监督管理条例第十七条：注册证过期、首次注册没完成的特殊化妆品不能下单，也不能发料。 */
    @Test
    void specialCosmeticsCannotBeOrderedOrIssuedWithoutRegistration() throws Exception {
        long planned = ok(call(prod, "/api/mfg-orders", order())).get("id").asLong();
        ProductFiling expired = special(FilingStatus.FILED, time.today().minusDays(1));
        assertThat(preview().get("gate").asText()).isEqualTo("ORDER");
        call(prod, "/api/mfg-orders", order()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("已于 " + time.today().minusDays(1) + " 到期，不能下生产单")));
        assertThat(read(prod, "/api/mfg-orders/" + planned + "/readiness").get("gate").asText()).isEqualTo("ISSUE");
        call(prod, "/api/mfg-orders/" + planned + "/issue", Map.of()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("不能发料")));

        // 换发新证后按新证判断
        ProductFiling renewed = special(FilingStatus.FILED, time.today().plusYears(5));
        assertThat(check(preview(), "FILING").get("ok").asBoolean()).isTrue();

        // 从来没有完成过注册、首次注册在办
        filings.deleteAll(List.of(expired, renewed));
        List<ProductFiling> filed = filings.findAll().stream().filter(f -> f.getFgItemId().equals(serum) && f.getStatus() == FilingStatus.FILED).toList();
        filed.forEach(f -> f.setStatus(FilingStatus.WITHDRAWN));
        filings.saveAll(filed);
        // 普通化妆品没备案：可以下单，但提示到放行会被拦
        assertThat(check(preview(), "FILING").get("gate").asText()).isEqualTo("RELEASE");
        ProductFiling pending = special(FilingStatus.REVIEWING, null);
        call(prod, "/api/mfg-orders", order()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("注册还没有完成")));
        filings.delete(pending);
        List<ProductFiling> back = filings.findAllById(filed.stream().map(ProductFiling::getId).toList());
        back.forEach(f -> f.setStatus(FilingStatus.FILED));
        filings.saveAll(back);

        ok(call(prod, "/api/mfg-orders/" + planned + "/cancel", Map.of("reason", "测试取消")));
    }

    @Test
    void aFactoryWhoseLicenceExpiredAfterOrderingCannotReceiveMaterials() throws Exception {
        long planned = ok(call(prod, "/api/mfg-orders", order())).get("id").asLong();
        var f = partners.findById(factory).orElseThrow();
        LocalDate was = f.getLicenseExpiry();
        f.setLicenseExpiry(time.today().minusDays(1));
        partners.save(f);
        call(prod, "/api/mfg-orders/" + planned + "/issue", Map.of()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("过期，不能发料")));
        JsonNode v = read(prod, "/api/mfg-orders/" + planned + "/readiness");
        assertThat(check(v, "FACTORY").get("gate").asText()).isEqualTo("ISSUE");
        f = partners.findById(factory).orElseThrow();
        f.setLicenseExpiry(was);
        partners.save(f);

        // 没发料之前受托厂不能回传生产中，接单、排产、备注照常
        String oem = login("oem1");
        String url = "/api/portal/oem/orders/" + planned + "/progress";
        call(oem, url, Map.of("stage", "PRODUCING")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("还没有发料")));
        ok(call(oem, url, Map.of("stage", "SCHEDULED")));
        ok(call(prod, "/api/mfg-orders/" + planned + "/cancel", Map.of("reason", "测试取消")));
    }

    @Test
    void dashboardMarksTheTodosOfTheCurrentRole() throws Exception {
        JsonNode all = read(login("admin"), "/api/dashboard");
        assertThat(all.get("personal").asBoolean()).isFalse();
        for (String u : List.of("purchase1", "prod1", "qa1", "qso1", "sales1", "finance1")) {
            JsonNode d = read(login(u), "/api/dashboard");
            assertThat(d.get("personal").asBoolean()).as(u).isTrue();
            // 别的岗位的待办还能看，只是不算自己的
            assertThat(d.get("todoTotal")).isEqualTo(all.get("todoTotal"));
            assertThat(d.get("mineTotal").asInt()).as(u).isLessThan(d.get("todoTotal").asInt());
        }
        JsonNode qso = read(login("qso1"), "/api/dashboard");
        for (JsonNode t : qso.get("todos")) {
            if (t.get("kind").asText().equals("DEALER_ORDER")) {
                assertThat(t.get("mine").asBoolean()).isFalse();
            }
        }
        assertThat(read(login("viewer1"), "/api/dashboard").get("personal").asBoolean()).isFalse();
    }
}
