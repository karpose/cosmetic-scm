package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import com.cosmetic.scm.audit.AuditRepository;
import com.cosmetic.scm.batchfix.BatchCorrectionService;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.rules.ShelfLife;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.qms.RetainSampleRepository;
import com.cosmetic.scm.report.ReportService;
import com.cosmetic.scm.trace.TraceService;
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

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-correction;MODE=MySQL;DB_CLOSE_DELAY=-1")
class BatchCorrectionTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired BatchRepository batches;
    @Autowired BatchCorrectionService service;
    @Autowired RetainSampleRepository samples;
    @Autowired DashboardService dashboard;
    @Autowired TraceService trace;
    @Autowired ReportService reports;
    @Autowired AuditRepository audit;
    @Autowired TimeProvider time;

    private static final Map<String, String> SIGN = Map.of("password", DemoDataLoader.DEMO_PASSWORD);
    private static final Map<String, String> CHANGE = Map.of("extBatchNo", "FIX-101", "reason", "核对原件");

    private JsonNode send(String who, String path, Object body, int expected) throws Exception {
        String role = switch (who) {
            case "qa1" -> "QA";
            case "qso1" -> "QSO";
            default -> "SALES";
        };
        byte[] response = mvc.perform(post("/api/batch-corrections/" + path).with(user(who).roles(role))
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsByteArray();
        return json.readTree(response);
    }

    private Batch batch(String ext) {
        return batches.findByExtBatchNo(ext).get(0);
    }

    private boolean todo(String no) {
        return dashboard.summary().todos().stream().anyMatch(t -> t.kind().equals("BATCH_CORRECTION")
                && no.equals(t.ref()) && t.route().equals("/quality?tab=corrections"));
    }

    @Test
    void approvalUpdatesTraceAndRetentionWithAudit() throws Exception {
        Batch b = batch("HC-A-01");
        String path = b.getId().toString();
        var mfg = b.getMfgDate().minusDays(1);
        var exp = time.today().minusDays(1);
        var preview = service.impact(b.getId(), mfg, exp);
        assertThat(preview.shipments()).isNotEmpty();
        assertThat(preview.warning()).isTrue();
        assertThat(service.impact(b.getId(), mfg, time.today().plusDays(1)).warning()).isTrue();
        assertThat(service.impact(b.getId(), mfg, b.getExpDate()).warning()).isFalse();
        assertThat(preview.suggestedExpiry()).isNotNull();
        JsonNode req = send("qa1", path, Map.of("extBatchNo", "NEW-OEM", "mfgDate", mfg, "expDate", exp, "reason", "更正函"), 200);
        String no = req.get("correctionNo").asText();
        String approve = path + "/" + req.get("id") + "/approve";
        assertThat(todo(no)).isTrue();
        send("qa1", path, CHANGE, 400);
        send("qa1", approve, SIGN, 403);
        send("qso1", approve, Map.of("password", "wrong"), 400);
        assertThat(trace.search("NEW-OEM")).isEmpty();
        assertThat(send("qso1", approve, SIGN, 200).get("status").asText()).isEqualTo("CORRECTED");
        assertThat(todo(no)).isFalse();
        assertThat(trace.search("HC-A-01")).isEmpty();
        assertThat(trace.search("NEW-OEM")).extracting(TraceService.LotHit::batchNo).containsExactly(b.getBatchNo());
        Batch updated = batch("NEW-OEM");
        assertThat(updated.getStatus()).isEqualTo(b.getStatus());
        assertThat(updated.getQtyIn()).isEqualByComparingTo(b.getQtyIn());
        assertThat(updated.getMfgDate()).isEqualTo(mfg);
        assertThat(updated.getExpDate()).isEqualTo(exp);
        assertThat(samples.findByBatchIdIn(List.of(b.getId()))).isNotEmpty()
                .allSatisfy(s -> assertThat(s.getRetainUntil()).isEqualTo(ShelfLife.retainUntil(exp)));
        assertThat(audit.findAllByOrderByIdDesc(PageRequest.of(0, 10))).anySatisfy(a -> {
            assertThat(a.getUsername()).isEqualTo("qso1");
            assertThat(a.getReason()).isEqualTo("更正函");
            assertThat(a.getDetail()).contains(no, "qa1", "HC-A-01 → NEW-OEM", b.getExpDate() + " → " + exp);
        });
        send("qso1", approve, SIGN, 400);
    }

    @Test
    void permissionsValidationAndResubmission() throws Exception {
        Batch b = batch("HC-A-02");
        String path = b.getId().toString();
        send("sales1", path, CHANGE, 403);
        send("qa1", path, Map.of("extBatchNo", "HC-A-02", "reason", "原值"), 400);
        send("qa1", path, Map.of("extBatchNo", "NEW", "reason", " "), 400);
        send("qa1", path, Map.of("mfgDate", time.today().plusDays(1), "reason", "未来"), 400);
        send("qa1", path, Map.of("expDate", b.getMfgDate(), "reason", "同日"), 400);
        String first = path + "/" + send("qso1", path, CHANGE, 200).get("id");
        send("qso1", first + "/approve", SIGN, 400);
        send("qa1", first + "/withdraw", Map.of(), 400);
        assertThat(send("qso1", first + "/withdraw", Map.of(), 200).get("status").asText()).isEqualTo("WITHDRAWN");
        String second = path + "/" + send("qa1", path, CHANGE, 200).get("id");
        send("qso1", second + "/reject", Map.of("note", " "), 400);
        assertThat(send("qso1", second + "/reject", Map.of("note", "补凭证"), 200).get("status").asText()).isEqualTo("REJECTED");
        var third = send("qa1", path, Map.of("mfgDate", b.getMfgDate().minusDays(1), "reason", "标签"), 200);
        assertThat(third.path("newExpDate").asText("")).isEmpty();
        send("qso1", path + "/" + third.get("id") + "/approve", SIGN, 200);
        assertThat(batch("HC-A-02").getExpDate()).isEqualTo(b.getExpDate());
    }

    @Test
    void supplierLotHistoryAndExport() throws Exception {
        Batch b = batch("HC-NA-NEW-03");
        String path = b.getId().toString();
        var req = send("qa1", path, Map.of("extBatchNo", "SUP-FIX-03", "reason", "来料标签"), 200);
        send("qso1", path + "/" + req.get("id") + "/approve", SIGN, 200);
        assertThat(trace.search("HC-NA-NEW-03")).isEmpty();
        assertThat(trace.search("SUP-FIX-03")).extracting(TraceService.LotHit::batchNo).containsExactly(b.getBatchNo());
        var response = mvc.perform(get("/api/batch-corrections").param("batchId", path).with(user("qa1").roles("QA")))
                .andExpect(status().isOk()).andReturn().getResponse();
        var history = json.readTree(response.getContentAsByteArray());
        assertThat(history.size()).isEqualTo(1);
        assertThat(history.at("/0/batchNo").asText()).isEqualTo(b.getBatchNo());
        assertThat(history.at("/0/correction/oldExtBatchNo").asText()).isEqualTo("HC-NA-NEW-03");
        assertThat(history.at("/0/correction/decidedBy").asText()).isEqualTo("qso1");
        assertThat(reports.export("batch-corrections", null, null).content()).isNotEmpty();
    }

    @Test
    void staleSnapshotIsRejectedAndReleasesPendingSlot() throws Exception {
        Batch b = batch("HC-A-00");
        String path = b.getId().toString();
        var req = send("qa1", path, CHANGE, 200);
        b.setExpDate(b.getExpDate().plusDays(1));
        batches.saveAndFlush(b);
        var decision = send("qso1", path + "/" + req.get("id") + "/approve", SIGN, 200);
        assertThat(decision.get("status").asText()).isEqualTo("REJECTED");
        assertThat(decision.get("decisionNote").asText()).contains("重新申请");
        assertThat(batch("HC-A-00").getExpDate()).isEqualTo(b.getExpDate());
        send("qa1", path, CHANGE, 200);
    }
}
