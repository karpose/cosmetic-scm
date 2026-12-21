package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.support.MySqlTestDb;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 换质量安全负责人的同时，现任在签授权：前任给出的授权必须全部撤销。
 * 这条在 MySQL 上出过问题（等锁后用普通查询找授权，可重复读下看不到刚提交的 6 份，见 docs/csv/07），H2 测不出来。
 */
@Tag("mysql")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-qso-race;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=20000")
class QsoHandoverRaceTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        MySqlTestDb.register(registry, "scm_qso_race");
    }

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;
    private static final String ADMIN_PWD = "Admin@123456";
    private static final String NEW_PWD = "Lamp#Rv2026x";
    private static final int DELEGATIONS = 6;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;

    private String login(String u, String p) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", u, "password", p)))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("token").asText();
    }

    private MvcResult call(String t, String url, Object body) throws Exception {
        return mvc.perform(post(url).header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body))).andReturn();
    }

    private JsonNode ok(MvcResult r) throws Exception {
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        return json.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    /** 登记一份任职草稿并上传任命文件，返回任职 id。 */
    private long draft(String admin, String user) throws Exception {
        long id = ok(call(admin, "/api/qso/appointments", Map.of("username", user, "personName", "姓名" + user, "majorField", "CHEMISTRY",
                "education", "本科", "yearsExperience", 8, "experience", "化妆品企业质量管理", "appointedOn", time.today().toString()))).get("id").asLong();
        mvc.perform(multipart("/api/attachments").file(new MockMultipartFile("file", "任命书.pdf", "application/pdf",
                        "%PDF-1.4 appoint".getBytes(StandardCharsets.UTF_8)))
                .param("ownerType", "QSO_APPOINTMENT").param("ownerId", String.valueOf(id)).header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk());
        return id;
    }

    @Test
    void handoverRevokesEveryDelegationGrantedAtTheSameTime() throws Exception {
        String admin = login("admin", ADMIN_PWD);
        List<String> chain = List.of("qso1", "qso_race2", "qso_race3", "qso_race4");
        for (String u : chain.subList(1, chain.size())) {
            ok(call(admin, "/api/users", Map.of("username", u, "displayName", "接任" + u, "password", NEW_PWD, "roles", List.of("QSO", "QA"))));
        }
        long current = draft(admin, chain.get(0));
        ok(call(admin, "/api/qso/appointments/" + current + "/activate", Map.of("password", ADMIN_PWD)));

        for (int round = 1; round < chain.size(); round++) {
            String qso = chain.get(round - 1);
            String token = login(qso, round == 1 ? PWD : NEW_PWD);
            String signPwd = round == 1 ? PWD : NEW_PWD;
            long next = draft(admin, chain.get(round));

            var pool = Executors.newFixedThreadPool(DELEGATIONS + 1);
            var ready = new CountDownLatch(DELEGATIONS + 1);
            var start = new CountDownLatch(1);
            List<Future<MvcResult>> grants = new ArrayList<>();
            Future<MvcResult> handover;
            try {
                handover = pool.submit(() -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    return call(admin, "/api/qso/appointments/" + next + "/activate", Map.of("password", ADMIN_PWD));
                });
                for (int i = 0; i < DELEGATIONS; i++) {
                    grants.add(pool.submit(() -> {
                        ready.countDown();
                        start.await(10, TimeUnit.SECONDS);
                        return call(token, "/api/qso/delegations", Map.of("delegateUsername", "qa1", "duties", List.of("RELEASE"),
                                "scope", "协助成品上市放行的记录审核", "validFrom", time.today().toString(),
                                "validTo", time.today().plusMonths(3).toString(), "consentOn", time.today().toString(),
                                "qualification", "化学本科，质量检验 3 年", "password", signPwd));
                    }));
                }
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
                start.countDown();
                ok(handover.get(60, TimeUnit.SECONDS));
                for (Future<MvcResult> g : grants) {
                    // 换人之前签的成功（随后被撤销），之后签的提示已经不是现任；都不能是 500
                    assertThat(g.get(60, TimeUnit.SECONDS).getResponse().getStatus()).isIn(200, 400);
                }
            } finally {
                pool.shutdownNow();
            }

            JsonNode overview = json.readTree(mvc.perform(get("/api/qso").header("Authorization", "Bearer " + admin))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
            assertThat(overview.get("current").get("id").asLong()).as("第 %d 轮接任", round).isEqualTo(next);
            long previous = current;
            Set<String> numbers = new HashSet<>();
            for (JsonNode d : overview.get("delegations")) {
                assertThat(numbers.add(d.get("delegationNo").asText())).as("授权编号重复").isTrue();
                if (d.get("appointmentId").asLong() == previous) {
                    assertThat(d.get("state").asText()).as("第 %d 轮前任的授权 %s", round, d.get("delegationNo").asText()).isEqualTo("REVOKED");
                }
            }
            current = next;
        }
    }
}
