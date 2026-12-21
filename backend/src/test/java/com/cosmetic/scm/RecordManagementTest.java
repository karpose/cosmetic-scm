package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.qms.GmpEvidenceService;
import com.cosmetic.scm.qms.RecordChecks;
import com.cosmetic.scm.qms.RecordTodoProvider;
import com.cosmetic.scm.security.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-record-management;MODE=MySQL;DB_CLOSE_DELAY=-1")
class RecordManagementTest {
    private static final String BASE = "/api/qms/records";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;
    @Autowired GmpEvidenceService evidence;
    @Autowired RecordChecks checks;
    @Autowired RecordTodoProvider provider;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate db;

    private String auth(String username) throws Exception {
        var body = Map.of("username", username, "password", username.equals("admin") ? "Admin@123456" : DemoDataLoader.DEMO_PASSWORD);
        return "Bearer " + ok(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(body)))).path("token").asText();
    }

    private ResultActions write(String auth, String path, Object body) throws Exception {
        return mvc.perform(post(BASE + path).header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)));
    }

    private ResultActions attach(String auth, JsonNode drill) throws Exception {
        return mvc.perform(multipart("/api/attachments").file(new MockMultipartFile("file", "drill.pdf",
                "application/pdf", "%PDF-1.4 drill".getBytes(StandardCharsets.UTF_8)))
                .param("ownerType", "BACKUP_DRILL").param("ownerId", drill.path("id").asText()).header("Authorization", auth));
    }

    private JsonNode ok(ResultActions response) throws Exception {
        return json.readTree(response.andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    private GmpEvidenceService.Evidence item(LocalDate day) {
        return evidence.evidence(day, day).stream().filter(e -> e.itemNo() == 17).findFirst().orElseThrow();
    }

    private Map<String, Object> drill(String performer, boolean success) {
        return Map.of("recordDate", time.today(), "backupRef", "backup.sql", "restoreEnv", "隔离库",
                "checksDone", "核对批次和审计日志", "successful", success, "performerId", users.findByUsername(performer).orElseThrow().getId());
    }

    @Test
    void roleAndIdentityChecks() throws Exception {
        String qa = auth("qa1");
        String qso = auth("qso1");
        for (String path : new String[]{BASE, "/api/attachments?ownerType=BACKUP_DRILL&ownerId=1",
                "/api/reports/access-reviews", "/api/reports/backup-drills"}) {
            mvc.perform(get(path).header("Authorization", qa)).andExpect(status().isForbidden());
        }
        write(qa, "/drills", drill("admin", true)).andExpect(status().isForbidden());
        write(qa, "/reviews/1/void", Map.of("reason", "错误")).andExpect(status().isForbidden());
        write(qso, "/drills", drill("qso1", true)).andExpect(status().isBadRequest());
        write(qso, "/drills", drill("oem1", true)).andExpect(status().isBadRequest());
        write(qso, "/reviews", Map.of("recordDate", time.today(), "reviewScope", "内部", "issuesFound", true,
                "resolution", "待处理")).andExpect(status().isBadRequest());
    }

    @Test
    void snapshotsPeriodsFailuresAndVoids() throws Exception {
        String admin = auth("admin");
        String qso = auth("qso1");
        LocalDate day = time.today();
        db.update("update controlled_doc set procedures = 'RECORDS' where doc_code = 'SOP-QA-001'");
        db.update("update doc_revision set status = 'APPROVED', effective_date = ? where doc_id in "
                + "(select id from controlled_doc where doc_code = 'SOP-QA-001')", day);
        assertThat(provider.todos()).extracting(Todo::kind).containsExactly("ACCESS_REVIEW", "BACKUP_DRILL");
        assertThat(item(day).level()).isEqualTo("WARN");

        JsonNode review = ok(write(admin, "/reviews", Map.of("recordDate", day, "reviewScope", "所有内部账号",
                "issuesFound", true, "findings", "岗位变动", "resolution", "已撤权")));
        assertThat(review.path("reviewer").asText()).isEqualTo("admin");
        assertThat(review.path("accountSnapshot").asText()).contains("admin", "ADMIN", "QSO").doesNotContain("oem1", "dealer1", "sup1");
        assertThat(review.path("accountCount").asInt()).isEqualTo(users.enabledInternalCandidates().stream().filter(u -> !u.isPortal()).toList().size());
        JsonNode success = ok(write(qso, "/drills", drill("admin", true)));
        assertThat(success.path("reviewer").asText()).isEqualTo("qso1");
        JsonNode file = ok(attach(qso, success));
        String download = "/api/attachments/" + file.path("id").asLong() + "/download";
        mvc.perform(get(download).header("Authorization", auth("qa1"))).andExpect(status().isForbidden());
        mvc.perform(get(download).header("Authorization", admin)).andExpect(status().isOk());
        assertThat(provider.todos()).isEmpty();
        assertThat(item(day).level()).isEqualTo("OK");
        assertThat(item(day.minusDays(1)).summary()).contains("尚无有效账号权限复核", "尚无成功的备份恢复演练");
        assertThat(checks.asOf(day.plusMonths(6)).review().ok()).isTrue();
        assertThat(checks.asOf(day.plusMonths(6).plusDays(1)).review().ok()).isFalse();
        assertThat(checks.asOf(day.plusMonths(12)).drill().ok()).isTrue();
        assertThat(checks.asOf(day.plusMonths(12).plusDays(1)).drill().ok()).isFalse();

        JsonNode failed = ok(write(qso, "/drills", drill("admin", false)));
        assertThat(item(day).level()).isEqualTo("WARN");
        assertThat(item(day).summary()).contains("失败");
        assertThat(provider.todos()).extracting(Todo::kind).containsExactly("BACKUP_DRILL");
        var reason = Map.of("reason", "误录演练");
        String path = "/drills/" + failed.path("id").asLong() + "/void";
        write(admin, path, Map.of("reason", " ")).andExpect(status().isBadRequest());
        write(admin, path, reason).andExpect(status().isOk());
        write(admin, path, reason).andExpect(status().isBadRequest());
        assertThat(item(day).level()).isEqualTo("OK");
        write(admin, "/drills/" + success.path("id").asLong() + "/void", reason).andExpect(status().isOk());
        attach(admin, success).andExpect(status().isBadRequest());
        mvc.perform(get(download).header("Authorization", admin)).andExpect(status().isOk());
        write(qso, "/reviews/" + review.path("id").asLong() + "/void", Map.of("reason", "复核范围填错")).andExpect(status().isOk());
        JsonNode ledger = ok(mvc.perform(get(BASE).header("Authorization", qso)));
        assertThat(ledger.path("reviews").get(0).path("voidedBy").asText()).isEqualTo("qso1");
        assertThat(ledger.path("drills").size()).isEqualTo(2);
        JsonNode past = ok(mvc.perform(get(BASE).param("year", String.valueOf(day.getYear() - 1)).header("Authorization", admin)));
        assertThat(past.path("drills").size()).isZero();
        assertThat(past.path("reviews").size()).isZero();
        assertThat(db.queryForObject("select count(*) from audit_log where action = '作废备份恢复演练' and reason = '误录演练'", Long.class)).isEqualTo(2L);
        assertThat(provider.todos()).hasSize(2);
        assertThat(item(day).level()).isEqualTo("WARN");
    }
}
