package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.cosmetic.scm.audit.AuditRepository;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.RawMaterialKind;
import com.cosmetic.scm.domain.RawMaterialStatus;
import com.cosmetic.scm.master.RawMaterialComponent;
import com.cosmetic.scm.master.RawMaterialComponentRepository;
import com.cosmetic.scm.master.RawMaterialProfile;
import com.cosmetic.scm.master.RawMaterialProfileRepository;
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

@Tag("mysql")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-raw-import;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=20000")
class RawMaterialImportTest {

    private static final String URL = "/api/raw-materials/import";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        MySqlTestDb.register(registry, "scm_raw_import");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RawMaterialProfileRepository profiles;
    @Autowired RawMaterialComponentRepository components;
    @Autowired AuditRepository audit;

    private final Map<String, String> tokens = new HashMap<>();

    private JsonNode ok(ResultActions r) throws Exception {
        return json.readTree(r.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private String token(String user) throws Exception {
        if (!tokens.containsKey(user)) {
            String password = "admin".equals(user) ? "Admin@123456" : DemoDataLoader.DEMO_PASSWORD;
            tokens.put(user, "Bearer " + ok(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(Map.of("username", user, "password", password))))).get("token").asText());
        }
        return tokens.get(user);
    }

    private ResultActions send(String user, String url, Object data) throws Exception {
        return mvc.perform(post(url).header("Authorization", token(user)).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(data)));
    }

    private long rm(String code) throws Exception {
        return ok(send("admin", "/api/items", Map.of("code", code, "name", "原料" + code, "itemType", "RM",
                "unit", "g", "active", true, "shelfMonths", 36))).get("id").asLong();
    }

    private JsonNode upload(List<?> rows, boolean dryRun) throws Exception {
        return ok(send("purchase1", URL, Map.of("rows", rows, "dryRun", dryRun)));
    }

    private static Map<String, Object> row(String code, String kind, String maker) {
        return new HashMap<>(Map.of("itemCode", code, "kind", kind, "makerName", maker));
    }

    private static Map<String, Object> part(String code, String maker, String inci, int pct) {
        Map<String, Object> r = row(code, "复配原料", maker);
        r.putAll(Map.of("cnName", "组分" + inci, "inciName", inci, "pct", pct));
        return r;
    }

    @Test
    void previewAndImportKeepOrderAndShareNumbersWithRegistration() throws Exception {
        long id = rm("RI-A");
        String url = "/api/raw-materials/" + id + "/profiles";
        String registered = ok(send("qa1", url, Map.of("kind", "SINGLE", "makerName", "甲厂"))).get("profileNo").asText();
        var a = part("RI-A", " Café ", "First", 40);
        a.putAll(Map.of("grade", "A", "casNo", "1234-56-6", "maxPct", 45));
        var b = part("ri-a", "CAFE", "Second", 60);
        b.putAll(Map.of("grade", " a ", "kind", "COMPOUND"));
        var rows = List.of(a, row("RI-A", "香精", "乙厂"), b, row("RI-A", "WATER", "自制"));
        long partsBefore = components.count();
        token("purchase1");
        long logs = audit.count();
        JsonNode preview = upload(rows, true);
        assertThat(preview.get("errors").size()).isZero();
        assertThat(preview.get("total").asInt()).isEqualTo(4);
        assertThat(preview.get("created").asInt()).isEqualTo(3);
        assertThat(preview.get("updated").asInt()).isZero();
        assertThat(preview.get("applied").asBoolean()).isFalse();
        assertThat(profiles.findByItemIdOrderByIdDesc(id)).hasSize(1);
        assertThat(components.count()).isEqualTo(partsBefore);
        assertThat(audit.count()).isEqualTo(logs);

        assertThat(upload(rows, false).get("applied").asBoolean()).isTrue();
        assertThat(audit.count()).isEqualTo(logs + 1);
        assertThat(audit.findFirstByActionOrderByIdDesc("批量导入原料资料").orElseThrow().getDetail()).contains("4 行", "待质量安全负责人签批");
        var all = profiles.findByItemIdOrderByIdDesc(id);
        assertThat(all).extracting(RawMaterialProfile::getKind).containsExactly(RawMaterialKind.WATER, RawMaterialKind.FRAGRANCE,
                RawMaterialKind.COMPOUND, RawMaterialKind.SINGLE);
        assertThat(all).extracting(RawMaterialProfile::getStatus).containsOnly(RawMaterialStatus.PENDING);
        assertThat(all).extracting(RawMaterialProfile::getProfileNo).contains(registered).doesNotHaveDuplicates();
        assertThat(all.get(2).getCreatedBy()).isEqualTo("purchase1");
        var parts = components.findByProfileIdInOrderByProfileIdAscLineNoAsc(List.of(all.get(2).getId()));
        assertThat(parts).extracting(RawMaterialComponent::getLineNo).containsExactly(1, 2);
        assertThat(parts).extracting(RawMaterialComponent::getInciName).containsExactly("First", "Second");
        assertThat(parts.get(0).getCnName()).isEqualTo("组分First");
        assertThat(parts.get(0).getCasNo()).isEqualTo("1234-56-6");
        assertThat(parts.get(0).getPct()).isEqualByComparingTo("40");
        assertThat(parts.get(0).getMaxPct()).isEqualByComparingTo("45");
        assertThat(parts.get(1).getPct()).isEqualByComparingTo("60");
    }

    private static String messages(JsonNode result, int line) {
        StringBuilder text = new StringBuilder();
        for (JsonNode e : result.get("errors")) {
            if (e.get("line").asInt() == line) text.append(e.get("message").asText());
        }
        return text.toString();
    }

    @Test
    void onePendingSourceBlocksTheWholeFile() throws Exception {
        long id = rm("RI-B");
        ok(send("qa1", "/api/raw-materials/" + id + "/profiles", Map.of("kind", "SINGLE", "makerName", "甲厂", "grade", "A")));
        var duplicate = row("RI-B", "单一成分", " 甲厂 ");
        duplicate.put("grade", "a");
        token("purchase1");
        long logs = audit.count();
        long count = components.count();
        JsonNode result = upload(List.of(part("RI-B", "乙厂", "X", 50), duplicate, part("RI-B", "乙厂", "Y", 50)), false);
        assertThat(result.get("applied").asBoolean()).isFalse();
        assertThat(result.get("errors").size()).isEqualTo(1);
        assertThat(messages(result, 3)).contains("待签批");
        assertThat(profiles.findByItemIdOrderByIdDesc(id)).hasSize(1);
        assertThat(components.count()).isEqualTo(count);
        assertThat(audit.count()).isEqualTo(logs);
    }

    @Test
    void reportsIndependentProblemsOnTheirExcelLines() throws Exception {
        long id = rm("RI-C");
        ok(send("admin", "/api/items", Map.of("code", "RI-FG", "name", "成品", "itemType", "FG",
                "unit", "瓶", "active", true, "shelfMonths", 36, "netG", 100, "filingNo", "备案RI-FG")));
        var bad = part("RI-C", "甲厂", "first", 49);
        bad.putAll(Map.of("casNo", "1234-56-7", "maxPct", 40));
        var inconsistent = row("RI-C", "香精", "乙厂");
        inconsistent.putAll(Map.of("tradeName", "商品", "fileRef", "文件", "useLimits", "限制"));
        List<Object> rows = new ArrayList<>();
        rows.add(part("RI-C", "甲厂", "First", 50)); // 第 2 行
        rows.add(row("UNKNOWN", "生产用水", "自制"));
        rows.add(row("RI-FG", "SINGLE", "工厂"));
        rows.add(bad);
        rows.add(row("RI-C", "未知", "丙厂"));
        rows.add(Map.of());
        rows.add(row("RI-C", "单一成分", "乙厂"));
        rows.add(inconsistent);
        rows.add(Map.of("itemCode", "RI-C", "kind", "SINGLE", "makerName", "丁厂", "pct", 1));
        rows.add(row("RI-C", "SINGLE", "丁厂"));
        rows.add(part("RI-C", "戊厂", "X", 50));
        rows.add(row("RI-C", "复配原料", "戊厂"));
        rows.add(part("RI-C", "戊厂", "Y", 50));
        rows.add(Map.of("itemCode", "RI-C", "kind", "FRAGRANCE", "makerName", "己厂", "cnName", "字".repeat(201)));
        rows.add(null);
        JsonNode result = upload(rows, false);
        assertThat(result.get("applied").asBoolean()).isFalse();
        assertThat(result.get("errors").findValues("line").stream().map(JsonNode::asInt).toList()).isSorted();
        assertThat(result.at("/errors/0/code").asText()).isEqualTo("RI-C");
        assertThat(messages(result, 2)).contains("合计是 99%");
        assertThat(messages(result, 3)).contains("物料编码不存在");
        assertThat(messages(result, 4)).contains("不是原料");
        assertThat(messages(result, 5)).contains("第 2 个组分", "CAS 号", "重复", "上限不能小于");
        assertThat(messages(result, 6)).contains("无法识别");
        assertThat(messages(result, 7)).contains("物料编码", "类型", "生产商");
        assertThat(messages(result, 9)).contains("类型", "商品名", "安全信息文件", "使用限制", "不一致");
        assertThat(messages(result, 10)).contains("不用列组分");
        assertThat(messages(result, 11)).contains("只能写一行");
        assertThat(messages(result, 13)).contains("填写组分");
        assertThat(messages(result, 15)).contains("中文名", "200", "INCI", "含量");
        assertThat(messages(result, 16)).contains("空行");
        assertThat(profiles.findByItemIdOrderByIdDesc(id)).isEmpty();
    }

    @Test
    void fragranceMayListPartsAndStillUsesRegistrationLimits() throws Exception {
        long id = rm("RI-G");
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            var r = part("RI-G", "香料厂", "Example " + i, 1);
            r.put("kind", i == 0 ? "香精" : "FRAGRANCE");
            rows.add(r);
        }
        assertThat(messages(upload(rows, false), 2)).contains("最多登记 100 个组分", "不能超过 100%");
        assertThat(profiles.findByItemIdOrderByIdDesc(id)).isEmpty();
        assertThat(upload(rows.subList(0, 2), false).get("applied").asBoolean()).isTrue();
        assertThat(profiles.findByItemIdOrderByIdDesc(id)).hasSize(1);
    }

    @Test
    void checksRequestSizeAndPermissions() throws Exception {
        var row = row("RI-D", "单一成分", "甲厂");
        for (String user : List.of("sales1", "viewer1")) {
            send(user, URL, Map.of("rows", List.of(row))).andExpect(status().isForbidden());
        }
        send("qa1", URL, Map.of("rows", List.of())).andExpect(status().isBadRequest());
        send("qa1", URL, Map.of("rows", Collections.nCopies(5001, row))).andExpect(status().isBadRequest());
    }

    @Test
    void concurrentImportsInOppositeOrderCreateOnlyOneBatch() throws Exception {
        long a = rm("RI-E");
        long b = rm("RI-F");
        var first = row("RI-E", "SINGLE", "甲厂");
        var second = row("RI-F", "SINGLE", "乙厂");
        token("purchase1");
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var left = pool.submit(() -> {
                start.await();
                return upload(List.of(first, second), false);
            });
            var right = pool.submit(() -> {
                start.await();
                return upload(List.of(second, first), false);
            });
            start.countDown();
            JsonNode x = left.get(30, TimeUnit.SECONDS);
            JsonNode y = right.get(30, TimeUnit.SECONDS);
            assertThat(x.get("applied").asBoolean()).isNotEqualTo(y.get("applied").asBoolean());
            assertThat(messages(x.get("applied").asBoolean() ? y : x, 2)).contains("待签批");
            assertThat(profiles.findByItemIdOrderByIdDesc(a)).hasSize(1);
            assertThat(profiles.findByItemIdOrderByIdDesc(b)).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }
}
