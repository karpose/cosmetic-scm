package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.analytics.SupplierPerformanceService;
import com.cosmetic.scm.analytics.SupplierPerformanceService.SupplierPerfRow;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.AuditResult;
import com.cosmetic.scm.domain.AuditType;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.ShipmentStatus;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.purchase.PoShipment;
import com.cosmetic.scm.purchase.PoShipmentRepository;
import com.cosmetic.scm.purchase.PurchaseOrder;
import com.cosmetic.scm.purchase.PurchaseOrderRepository;
import com.cosmetic.scm.qms.SupplierAudit;
import com.cosmetic.scm.qms.SupplierAuditRepository;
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

/** 供应商绩效月度考核台账与导出测试。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-perf-score;MODE=MySQL;DB_CLOSE_DELAY=-1")
class SupplierPerformanceTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;
    @Autowired SupplierPerformanceService performance;
    @Autowired PartnerRepository partners;
    @Autowired PurchaseOrderRepository orders;
    @Autowired ItemRepository items;
    @Autowired BatchRepository batches;
    @Autowired SupplierAuditRepository audits;
    @Autowired PoShipmentRepository shipments;

    private String login(String u) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", u, "password", PWD))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("token").asText();
    }

    @Test
    void firstPromiseAndOverdueOpenOrdersDetermineDeliveryRate() {
        LocalDate today = time.today();
        Long id = supplier("PERF-DUE");
        // 首次承诺前天，后改为明天，今天到齐仍算迟到。
        order(id, "LATE", today.minusDays(2), today.plusDays(1), PoStatus.RECEIVED, today);
        order(id, "OPEN", null, today.minusDays(1), PoStatus.OPEN, null);
        order(id, "CANCEL", null, today.minusDays(1), PoStatus.CANCELLED, null);
        order(id, "FUTURE", null, today.plusDays(2), PoStatus.OPEN, null);

        var row = row(id, null);
        assertThat(row.duePoCount()).isEqualTo(2);
        assertThat(row.onTimePoCount()).isZero();
        assertThat(row.onTimeRatePct()).isEqualByComparingTo("0.0");
    }

    @Test
    void defaultScoresMatchAuditPageForEverySupplier() throws Exception {
        LocalDate today = time.today();
        Long id = supplier("PERF-SCORE");
        Long empty = supplier("PERF-EMPTY");
        var early = order(id, "EARLY", today.plusDays(5), today.plusDays(5), PoStatus.RECEIVED, today);
        PoShipment shipment = new PoShipment();
        shipment.setPoId(early.getId());
        shipment.setShipmentNo("PERF-DISPUTE");
        shipment.setStatus(ShipmentStatus.RECEIVED);
        shipment.setShipDate(today);
        shipment.setCreatedBy("sup1");
        shipment.setCreatedAt(time.now());
        shipment.setReceiptDisputedAt(time.now());
        shipment.setReceiptDisputeNote("实收数量有异议");
        shipments.save(shipment);

        Long item = material();
        batch(id, item, "OLD", today.minusMonths(13), SourceType.PO, BatchStatus.RELEASED);
        batch(id, item, "OPEN", today.minusMonths(9), SourceType.OPEN, BatchStatus.QUARANTINE);
        batch(id, item, "BAD", today, SourceType.PO, BatchStatus.REJECTED);
        audit(id, "FIRST", today, AuditResult.FAIL);
        audit(id, "SECOND", today, AuditResult.CONDITIONAL);
        audit(id, "BACKFILL", today.minusDays(1), AuditResult.PASS);

        String token = login("qa1");
        Map<Long, JsonNode> bySupplier = new HashMap<>();
        for (JsonNode r : getRows("/api/analytics/supplier-performance", token)) {
            bySupplier.put(r.get("supplierId").asLong(), r);
        }
        JsonNode score = bySupplier.get(id);
        assertThat(score.get("totalBatches").asInt()).isEqualTo(2);
        assertThat(score.get("rejectedBatches").asInt()).isOne();
        assertThat(score.get("passRatePct").decimalValue()).isEqualByComparingTo("50.0");
        assertThat(score.get("duePoCount").asInt()).isOne();
        assertThat(score.get("onTimePoCount").asInt()).isOne();
        assertThat(score.get("receiptDisputeCount").asInt()).isOne();
        // 质量 50 × 1/2，交货 30 × 1，审核 20 × 0.6，异议不扣分。
        assertThat(score.get("score").asInt()).isEqualTo(67);
        assertThat(score.get("grade").asText()).isEqualTo("C");
        assertThat(bySupplier.get(empty).get("score").isNull()).isTrue();
        assertThat(bySupplier.get(empty).get("grade").isNull()).isTrue();
        assertThat(bySupplier.get(empty).get("passRatePct").isNull()).isTrue();

        for (JsonNode audit : getRows("/api/qms/audit-partners", token)) {
            if (PartnerKind.SUPPLIER.getLabel().equals(audit.get("kindLabel").asText())) {
                JsonNode perf = bySupplier.remove(audit.get("partnerId").asLong());
                assertThat(perf).as(audit.get("code").asText()).isNotNull();
                assertThat(perf.get("score")).isEqualTo(audit.get("score"));
                assertThat(perf.get("grade")).isEqualTo(audit.get("grade"));
            }
        }
        assertThat(bySupplier).isEmpty();
    }

    @Test
    void endDateIncludesThatDayButExcludesLaterProductionAndDeliveryDates() {
        Long id = supplier("PERF-END");
        LocalDate to = time.today().minusDays(2);
        order(id, "ON-END", to, to, PoStatus.RECEIVED, to);
        order(id, "AFTER-END", to.plusDays(1), to.plusDays(1), PoStatus.OPEN, null);
        Long item = material();
        batch(id, item, "ON-END", to, SourceType.OPEN, BatchStatus.RELEASED);
        batch(id, item, "AFTER-END", to.plusDays(1), SourceType.PO, BatchStatus.REJECTED);

        var row = row(id, to);
        assertThat(row.duePoCount()).isOne();
        assertThat(row.onTimePoCount()).isOne();
        assertThat(row.totalBatches()).isOne();
        assertThat(row.releasedBatches()).isOne();
        assertThat(row.rejectedBatches()).isZero();
        assertThat(row.score()).isEqualTo(100);
    }

    private JsonNode getRows(String path, String token) throws Exception {
        return json.readTree(mvc.perform(get(path).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private SupplierPerfRow row(Long id, LocalDate to) {
        return performance.report(null, to).stream().filter(r -> id.equals(r.supplierId())).findFirst().orElseThrow();
    }

    private Long supplier(String code) {
        Partner p = new Partner();
        p.setCode(code);
        p.setName("绩效测试供应商" + code);
        p.setKind(PartnerKind.SUPPLIER);
        return partners.save(p).getId();
    }

    private PurchaseOrder order(Long id, String no, LocalDate first, LocalDate due, PoStatus status, LocalDate received) {
        PurchaseOrder po = new PurchaseOrder();
        po.setSupplierId(id);
        po.setPoNo("PERF-" + no);
        po.setOrderDate(time.today().minusDays(10));
        po.setCreatedAt(po.getOrderDate().atStartOfDay());
        po.setCreatedBy("purchase1");
        po.setStatus(status);
        po.setFirstPromisedDate(first);
        po.setPromisedDate(first == null ? null : due);
        po.setExpectedDate(due);
        po.setLastReceivedOn(received);
        return orders.save(po);
    }

    private Long material() {
        return items.findByItemTypeAndActiveTrueAndCodeIn(ItemType.RM, List.of("RM-GLY-002")).get(0).getId();
    }

    private void batch(Long id, Long item, String no, LocalDate mfg, SourceType source, BatchStatus status) {
        Batch b = new Batch();
        b.setBatchNo("PERF-" + no);
        b.setPartnerId(id);
        b.setItemId(item);
        b.setMfgDate(mfg);
        b.setExpDate(mfg.plusYears(3));
        b.setSourceType(source);
        b.setSourceNo("PERF-" + no);
        b.setStatus(status);
        b.setQtyIn(BigDecimal.ONE);
        b.setCreatedAt(time.now());
        batches.save(b);
    }

    private void audit(Long id, String no, LocalDate date, AuditResult result) {
        SupplierAudit a = new SupplierAudit();
        a.setAuditNo("PERF-" + no);
        a.setPartnerId(id);
        a.setAuditType(AuditType.ROUTINE);
        a.setAuditDate(date);
        a.setResult(result);
        a.setAuditor("质量部");
        a.setSignedBy("qa1");
        a.setSignedAt(time.now());
        audits.save(a);
    }

    @Test
    void supplierPerformanceEndpointAndExcelExportWorkForInternalRoles() throws Exception {
        String qa = login("qa1");
        String body = mvc.perform(get("/api/analytics/supplier-performance").header("Authorization", "Bearer " + qa))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode rows = json.readTree(body);
        assertThat(rows.isArray()).isTrue();
        assertThat(rows.size()).isGreaterThan(0);
        assertThat(rows.get(0).has("grade")).isTrue();
        assertThat(rows.get(0).has("activeContractCount")).isTrue();

        mvc.perform(get("/api/reports/supplier-performance").header("Authorization", "Bearer " + qa))
                .andExpect(status().isOk());
    }
}
