package com.cosmetic.scm.golive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.audit.AuditLog;
import com.cosmetic.scm.audit.AuditRepository;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** 管控参数生效值接口和启动时的审计。改了两个参数，用单独的库，不影响其他测试类。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"spring.datasource.url=jdbc:h2:mem:scm-controls;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "scm.oem.supervision-interval-days=60", "scm.transport.deviation-level=MAJOR"})
class ControlSettingsEndpointTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AuditRepository auditLogs;
    @Autowired AuditService audit;
    @Autowired ControlSettingsAudit startupAudit;

    private String login(String u) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", u, "password", DemoDataLoader.DEMO_PASSWORD))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("token").asText();
    }

    private List<AuditLog> controlAudits() {
        return auditLogs.findAllByOrderByIdDesc(PageRequest.of(0, 5000)).stream()
                .filter(a -> ControlSettingsAudit.ACTION.equals(a.getAction())).toList();
    }

    @Test
    void effectiveValuesAreReadOnlyVisibleToQualityAndAuditedOnStartup() throws Exception {
        String qso = login("qso1");
        JsonNode rows = json.readTree(mvc.perform(get("/api/golive/controls").header("Authorization", "Bearer " + qso))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(rows.size()).isEqualTo(ControlParam.values().length);
        JsonNode sup = null;
        JsonNode level = null;
        for (JsonNode r : rows) {
            if (r.get("code").asText().equals("OEM_SUPERVISION_INTERVAL")) {
                sup = r;
            }
            if (r.get("code").asText().equals("TRANSPORT_DEVIATION_LEVEL")) {
                level = r;
            }
        }
        assertThat(sup.get("value").asText()).isEqualTo("60");
        assertThat(sup.get("isDefault").asBoolean()).isFalse();
        assertThat(sup.get("env").asText()).isEqualTo("SCM_OEM_SUPERVISION_INTERVAL_DAYS");
        assertThat(level.get("display").asText()).isEqualTo("重大偏差");

        // 生产岗位看不到；没有修改接口
        mvc.perform(get("/api/golive/controls").header("Authorization", "Bearer " + login("prod1"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/golive/controls").header("Authorization", "Bearer " + qso)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().is4xxClientError());

        // 启动时记了一次（首次），操作人是系统
        List<AuditLog> logs = controlAudits();
        assertThat(logs).hasSize(1);
        assertThat(logs.get(0).getUsername()).isEqualTo("system");
        assertThat(logs.get(0).getDetail()).contains("oem.supervision-interval-days=60").contains("transport.deviation-level=MAJOR")
                .endsWith("首次记录");

        // 再次启动、值没变：不重复记
        startupAudit.run(null);
        assertThat(controlAudits()).hasSize(1);

        // 上次记的是默认值：这次启动记下改了哪两项
        audit.log(ControlSettingsAudit.ACTION, ControlSettingsAudit.TARGET, ControlSettings.SNAPSHOT_PREFIX
                + logs.get(0).getDetail().substring(ControlSettings.SNAPSHOT_PREFIX.length())
                .replace("oem.supervision-interval-days=60", "oem.supervision-interval-days=90")
                .replace("transport.deviation-level=MAJOR", "transport.deviation-level=MINOR"));
        startupAudit.run(null);
        AuditLog latest = controlAudits().get(0);
        assertThat(latest.getDetail()).contains("和上次启动相比：受托生产监督周期（oem.supervision-interval-days）90 天 → 60 天；"
                + "运输不符合生成的偏差等级（transport.deviation-level）微小偏差 → 重大偏差");
    }
}
