package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.cosmetic.scm.audit.AuditRepository;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.AuditResult;
import com.cosmetic.scm.purchase.PurchaseRule;
import com.cosmetic.scm.purchase.PurchaseRuleRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 采购合同和质量协议、供应商证照、条件变化的评估、审核整改。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-supplier-file;MODE=MySQL;DB_CLOSE_DELAY=-1")
class SupplierFileTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static final String BASE = "/api/supplier-files";
    private static int seq;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired SupplierSteps suppliers;
    @Autowired PurchaseRuleRepository rules;
    @Autowired AuditRepository audits;
    @Autowired DashboardService dashboard;
    @Autowired TimeProvider time;

    private final Map<String, String> tokens = new HashMap<>();
    private LocalDate today;

    @BeforeEach
    void setUp() {
        today = time.today();
        PurchaseRule r = rules.current();
        r.setRequireContract(false);
        rules.save(r);
    }

    private String token(String user) throws Exception {
        if (!tokens.containsKey(user)) {
            String pwd = "admin".equals(user) ? "Admin@123456" : PWD;
            tokens.put(user, json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("username", user, "password", pwd)))).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString()).get("token").asText());
        }
        return "Bearer " + tokens.get(user);
    }

    private ResultActions send(String user, MockHttpServletRequestBuilder r, Object body) throws Exception {
        r.header("Authorization", token(user));
        return mvc.perform(body == null ? r : r.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private JsonNode ok(ResultActions r) throws Exception {
        return json.readTree(r.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode read(String user, String path) throws Exception {
        return ok(send(user, get(path), null));
    }

    private static void refused(ResultActions r, String message) throws Exception {
        r.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString(message)));
    }

    private record Setup(long supplier, String name, long item) {
    }

    private Setup setup() throws Exception {
        String code = "SFL-" + ++seq;
        long supplier = suppliers.qualify(ok(send("admin", post("/api/partners"), Map.of("code", code + "S", "name", "供应商" + code, "kind", "SUPPLIER"))).get("id").asLong());
        long item = ok(send("admin", post("/api/items"), Map.of("code", code, "name", "物料" + code, "itemType", "RM", "unit", "kg",
                "shelfMonths", 24, "banned", false, "active", true))).get("id").asLong();
        return new Setup(supplier, "供应商" + code, item);
    }

    private ResultActions order(Setup s) throws Exception {
        return send("purchase1", post("/api/purchase-orders"), Map.of("supplierId", s.supplier(), "lines", List.of(Map.of("itemId", s.item(), "qty", BigDecimal.TEN))));
    }

    private Map<String, Object> contractReq(Setup s, String kind, LocalDate from, LocalDate to) {
        Map<String, Object> m = new HashMap<>(Map.of("supplierId", s.supplier(), "kind", kind, "title", "年度合同", "signedOn", today.toString(), "validFrom", from.toString()));
        if (to != null) {
            m.put("validTo", to.toString());
        }
        return m;
    }

    private void scan(long id) throws Exception {
        mvc.perform(multipart("/api/attachments").file(new MockMultipartFile("file", "合同.pdf", "application/pdf", "%PDF-1.4 test".getBytes(StandardCharsets.UTF_8)))
                .param("ownerType", "SUPPLIER_CONTRACT").param("ownerId", String.valueOf(id)).header("Authorization", token("purchase1"))).andExpect(status().isOk());
    }

    private ResultActions act(String user, long id, String action, Object body) throws Exception {
        return send(user, post(BASE + "/contracts/" + id + "/" + action), body);
    }

    private long signed(Setup s, String kind, LocalDate to, List<String> terms) throws Exception {
        long id = ok(send("purchase1", post(BASE + "/contracts"), contractReq(s, kind, today, to))).get("id").asLong();
        scan(id);
        ok(act("purchase1", id, "submit", null));
        ok(act("qso1", id, "approve", Map.of("terms", terms, "password", PWD)));
        return id;
    }

    private JsonNode check(Setup s) throws Exception {
        return read("purchase1", BASE + "/check?supplierId=" + s.supplier());
    }

    private List<String> todos(String kind) {
        return dashboard.summary().todos().stream().filter(t -> t.kind().equals(kind)).map(t -> t.label() + "|" + t.title() + "|" + t.ref() + "|" + t.detail()).toList();
    }

    @Test
    void contractGoesThroughScanAndQsoSignature() throws Exception {
        Setup s = setup();
        assertThat(check(s).get("warnings").toString()).contains("没有有效的采购合同");
        refused(send("purchase1", post(BASE + "/contracts"), contractReq(s, "PURCHASE", today, today.minusDays(1))), "结束日期不能早于");
        long id = ok(send("purchase1", post(BASE + "/contracts"), contractReq(s, "PURCHASE", today, today.plusDays(20)))).get("id").asLong();
        Map<String, Object> changed = contractReq(s, "PURCHASE", today, today.plusDays(20));
        changed.put("title", "改过的名称");
        assertThat(ok(send("purchase1", put(BASE + "/contracts/" + id), changed)).get("title").asText()).isEqualTo("改过的名称");
        refused(act("purchase1", id, "submit", null), "扫描件");
        scan(id);
        ok(act("purchase1", id, "submit", null));
        refused(send("purchase1", put(BASE + "/contracts/" + id), changed), "不能修改");
        assertThat(todos("SUPPLIER_CONTRACT_SIGN")).anyMatch(t -> t.contains("改过的名称"));
        act("purchase1", id, "approve", Map.of("terms", List.of("SPEC"), "password", PWD)).andExpect(status().isForbidden());
        ok(act("qso1", id, "reject", Map.of("note", "缺质量责任")));
        ok(act("purchase1", id, "submit", null));
        refused(act("qso1", id, "approve", Map.of("terms", List.of(), "password", PWD)), "写明了哪些约定");
        refused(act("qso1", id, "approve", Map.of("terms", List.of("SPEC"), "password", "wrong")), "密码");
        JsonNode v = ok(act("qso1", id, "approve", Map.of("terms", List.of("SPEC"), "password", PWD)));
        assertThat(v.get("state").asText()).isEqualTo("EXPIRING");

        // 只写了验收标准的，由质量协议补上双方质量责任
        assertThat(check(s).get("warnings").toString()).contains("没有写明双方质量责任").doesNotContain("物料验收标准");
        signed(s, "QUALITY", null, List.of("LIABILITY"));
        assertThat(check(s).get("warnings").toString()).doesNotContain("合同");
        assertThat(todos("SUPPLIER_CONTRACT_EXPIRING")).anyMatch(t -> t.contains(v.get("contractNo").asText()));

        // 续签以后不再提醒；终止要写原因，终止后又缺合同
        signed(s, "PURCHASE", today.plusDays(400), List.of("SPEC"));
        assertThat(todos("SUPPLIER_CONTRACT_EXPIRING")).noneMatch(t -> t.contains(v.get("contractNo").asText()));
        refused(act("purchase1", id, "terminate", Map.of("note", " ")), "原因");
        assertThat(ok(act("purchase1", id, "terminate", Map.of("note", "已续签"))).get("status").asText()).isEqualTo("TERMINATED");
        assertThat(audits.findAll()).anyMatch(a -> "签批采购合同".equals(a.getAction()) && v.get("contractNo").asText().equals(a.getTarget()));
    }

    @Test
    void registrantCannotSignOwnContract() throws Exception {
        Setup s = setup();
        long id = ok(send("qso1", post(BASE + "/contracts"), contractReq(s, "PURCHASE", today, null))).get("id").asLong();
        scan(id);
        ok(act("purchase1", id, "submit", null));
        refused(act("qso1", id, "approve", Map.of("terms", List.of("SPEC", "LIABILITY"), "password", PWD)), "不能是登记人");
    }

    @Test
    void missingContractOnlyRemindsUntilQsoSwitchesTheRule() throws Exception {
        Setup s = setup();
        JsonNode po = ok(order(s));
        assertThat(audits.findAll()).anyMatch(a -> po.get("poNo").asText().equals(a.getTarget()) && a.getDetail().contains("没有有效的采购合同"));
        assertThat(todos("SUPPLIER_CONTRACT_MISSING")).anyMatch(t -> t.contains("没有有效的采购合同"));
        Map<String, Object> on = Map.of("required", true, "reason", "质量部要求", "password", PWD);
        send("purchase1", post("/api/purchase-rules/contract"), on).andExpect(status().isForbidden());
        JsonNode view = ok(send("qso1", post("/api/purchase-rules/contract"), on));
        assertThat(view.get("requireContract").asBoolean()).isTrue();
        assertThat(view.get("contractChanges").get(0).get("after").asText()).isEqualTo("不能下单");
        refused(send("qso1", post("/api/purchase-rules/contract"), on), "没有变化");
        refused(order(s), "没有有效的采购合同，不能下单");
        assertThat(check(s).get("blocks").size()).isEqualTo(1);
        signed(s, "PURCHASE", null, List.of("SPEC", "LIABILITY"));
        ok(order(s));
    }

    @Test
    void contractScansAreHiddenFromRolesWithoutPrices() throws Exception {
        Setup s = setup();
        long id = signed(s, "PURCHASE", null, List.of("SPEC", "LIABILITY"));
        String url = "/api/attachments?ownerType=SUPPLIER_CONTRACT&ownerId=" + id;
        assertThat(read("finance1", url).size()).isEqualTo(1);
        send("sales1", get(url), null).andExpect(status().isForbidden());
        send("viewer1", get(url), null).andExpect(status().isForbidden());
        assertThat(read("viewer1", BASE + "/contracts").get("contracts").size()).isPositive();
        send("sup1", get(BASE + "/contracts"), null).andExpect(status().isForbidden());
    }

    @Test
    void requiredLicenseBlocksOrdersAfterExpiryAndRenewalRestoresThem() throws Exception {
        Setup s = setup();
        Map<String, Object> req = new HashMap<>(Map.of("supplierId", s.supplier(), "licenseType", "TRADE", "licenseNo", "JY-1", "required", true,
                "issuedOn", today.minusYears(3).toString(), "expiresOn", today.minusDays(1).toString()));
        long id = ok(send("purchase1", post(BASE + "/licenses"), req)).get("id").asLong();
        refused(send("purchase1", post(BASE + "/licenses"), req), "已经登记过");
        send("viewer1", post(BASE + "/licenses"), req).andExpect(status().isForbidden());
        refused(order(s), "经营许可证（JY-1）已于 " + today.minusDays(1) + " 过期，不能下单");
        assertThat(todos("SUPPLIER_LICENSE")).anyMatch(t -> t.contains("JY-1") && t.contains("不能下单"));

        String renew = BASE + "/licenses/" + id + "/renew";
        refused(send("purchase1", post(renew), Map.of("licenseNo", "JY-2", "expiresOn", today.minusDays(1).toString())), "要晚于原来的");
        long next = ok(send("purchase1", post(renew), Map.of("licenseNo", "JY-2", "expiresOn", today.plusYears(5).toString()))).get("id").asLong();
        refused(send("purchase1", post(renew), Map.of("licenseNo", "JY-3", "expiresOn", today.plusYears(6).toString())), "已经换证");
        JsonNode po = ok(order(s));
        for (JsonNode l : read("viewer1", BASE + "/licenses").get("licenses")) {
            if (l.path("id").asLong() == id) {
                assertThat(l.get("state").asText()).isEqualTo("REPLACED");
                assertThat(l.get("replacedByNo").asText()).isEqualTo("JY-2");
            }
        }

        // 不是下单必需的，过期只提醒，下单和收货时都看得到
        req.put("licenseType", "CERTIFICATE");
        req.put("licenseNo", "ISO-1");
        req.put("required", false);
        ok(send("purchase1", post(BASE + "/licenses"), req));
        ok(order(s));
        assertThat(read("purchase1", "/api/purchase-orders/" + po.get("id").asLong() + "/receipt-warnings").toString()).contains("ISO-1").contains("过期");
        send("purchase1", post(BASE + "/licenses/" + next + "/void"), Map.of("reason", "录错")).andExpect(status().isForbidden());
        assertThat(ok(send("qa1", post(BASE + "/licenses/" + next + "/void"), Map.of("reason", "录错"))).get("state").asText()).isEqualTo("VOIDED");
    }

    @Test
    void changeIsAssessedByQualityAndReauditClosesIt() throws Exception {
        Setup s = setup();
        Map<String, Object> req = Map.of("supplierId", s.supplier(), "types", List.of("SITE", "PROCESS"), "source", "NOTICE", "foundOn", today.toString(), "description", "搬迁");
        JsonNode c = ok(send("purchase1", post(BASE + "/changes"), req));
        String url = BASE + "/changes/" + c.get("id").asLong();
        assertThat(check(s).get("warnings").toString()).contains("条件变化还没评估");
        assertThat(todos("SUPPLIER_CHANGE_ASSESS")).anyMatch(t -> t.contains(c.get("changeNo").asText()));
        send("purchase1", post(url + "/assess"), Map.of("result", "NO_IMPACT", "opinion", "x", "password", PWD)).andExpect(status().isForbidden());
        refused(send("qa1", post(url + "/assess"), Map.of("result", "CORRECT", "opinion", "要整改", "password", PWD)), "整改措施");
        refused(send("qa1", post(url + "/assess"), Map.of("result", "CANCELLED", "opinion", "x", "password", PWD)), "评估结论");
        JsonNode done = ok(send("qa1", post(url + "/assess"), Map.of("result", "CORRECT", "opinion", "补验证资料", "password", PWD,
                "capa", Map.of("actionType", "CORRECTIVE", "description", "补工艺验证", "owner", "供应商张三", "dueDate", today.plusDays(30).toString()))));
        assertThat(done.get("capaNo").asText()).startsWith("CA");
        refused(send("qa1", post(url + "/cancel"), Map.of("reason", "x")), "不能撤回");

        // 重新审核：登记人不能自己评估；发现变化以前的审核不算，之后登记了审核才关闭
        JsonNode own = ok(send("qa1", post(BASE + "/changes"), req));
        String ownUrl = BASE + "/changes/" + own.get("id").asLong();
        refused(send("qa1", post(ownUrl + "/assess"), Map.of("result", "REAUDIT", "opinion", "x", "password", PWD)), "不能是登记人");
        Setup other = setup();
        Map<String, Object> later = new HashMap<>(req);
        later.put("supplierId", other.supplier());
        later.put("foundOn", today.toString());
        long otherId = ok(send("purchase1", post(BASE + "/changes"), later)).get("id").asLong();
        // setup 今天登记过审核，和发现变化同一天，算重新审核过
        assertThat(ok(send("qso1", post(BASE + "/changes/" + otherId + "/assess"), Map.of("result", "REAUDIT", "opinion", "现场核查", "password", PWD)))
                .get("waitingAudit").asBoolean()).isFalse();
    }

    @Test
    void reauditStaysOpenUntilAnAuditAfterTheChange() throws Exception {
        String code = "SFL-R" + ++seq;
        long supplier = ok(send("admin", post("/api/partners"), Map.of("code", code, "name", "供应商" + code, "kind", "SUPPLIER"))).get("id").asLong();
        suppliers.audit(supplier, today.minusDays(100), AuditResult.PASS);
        JsonNode c = ok(send("purchase1", post(BASE + "/changes"), Map.of("supplierId", supplier, "types", List.of("VIOLATION"), "source", "AUTHORITY",
                "foundOn", today.minusDays(3).toString(), "description", "抽检不合格公告")));
        ok(send("qso1", post(BASE + "/changes/" + c.get("id").asLong() + "/assess"), Map.of("result", "REAUDIT", "opinion", "现场核查", "password", PWD)));
        assertThat(todos("SUPPLIER_REAUDIT")).anyMatch(t -> t.contains(c.get("changeNo").asText()));
        suppliers.audit(supplier, today.minusDays(1), AuditResult.PASS);
        assertThat(todos("SUPPLIER_REAUDIT")).noneMatch(t -> t.contains(c.get("changeNo").asText()));
    }

    @Test
    void conditionalAuditIsFollowedByCapa() throws Exception {
        Setup s = setup();
        Map<String, Object> audit = new HashMap<>(Map.of("partnerId", s.supplier(), "auditDate", today.toString(), "auditType", "ROUTINE", "result", "CONDITIONAL",
                "findings", "检验记录不全", "auditor", "张工", "nextAuditDate", today.plusDays(90).toString(), "password", PWD));
        JsonNode a = ok(send("qa1", post("/api/qms/audits"), audit));
        assertThat(a.get("capas").size()).isZero();
        assertThat(todos("SUPPLIER_RECTIFY")).anyMatch(t -> t.contains(a.get("auditNo").asText()));
        // 补登整改用原来的 CAPA 接口，按审核编号对上
        ok(send("qa1", post("/api/qms/capas"), Map.of("sourceType", "AUDIT", "sourceNo", a.get("auditNo").asText(), "actionType", "CORRECTIVE", "description", "补齐检验记录",
                "owner", "供应商李四", "dueDate", today.plusDays(30).toString())));
        assertThat(todos("SUPPLIER_RECTIFY")).noneMatch(t -> t.contains(a.get("auditNo").asText()));

        audit.put("capa", Map.of("actionType", "CORRECTIVE", "description", "补齐记录", "owner", "李四", "dueDate", today.minusDays(1).toString()));
        refused(send("qa1", post("/api/qms/audits"), audit), "整改期限");
        audit.put("capa", Map.of("actionType", "CORRECTIVE", "description", "补齐记录", "owner", "李四", "dueDate", today.plusDays(10).toString()));
        assertThat(ok(send("qa1", post("/api/qms/audits"), audit)).get("capas").get(0).get("capaNo").asText()).startsWith("CA");
        audit.put("result", "PASS");
        refused(send("qa1", post("/api/qms/audits"), audit), "不用登记整改");
    }

    @Test
    void exportsWork() throws Exception {
        for (String key : List.of("supplier-contracts", "supplier-licenses", "supplier-changes", "supplier-audits")) {
            mvc.perform(get("/api/reports/" + key).header("Authorization", token("viewer1"))).andExpect(status().isOk());
        }
    }
}
