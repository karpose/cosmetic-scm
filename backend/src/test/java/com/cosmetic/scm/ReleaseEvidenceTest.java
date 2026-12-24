package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.oemcontract.OemContractService;
import com.cosmetic.scm.qms.GmpEvidenceService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 放行凭据和合同条款（V91，检查要点委托生产版第 6、8、13、18、24 项）：出厂检验报告文件、合同约定事项的补充确认、
 * 线下停产通知、受托厂审核分开记体系和产能。每个用例看的是不同的数据，但都改示例数据，用单独的库。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"spring.datasource.url=jdbc:h2:mem:scm-release-evidence;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "scm.oem.require-report-file-for-release=true"})
class ReleaseEvidenceTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TimeProvider time;
    @Autowired JdbcTemplate db;
    @Autowired GmpEvidenceService evidence;

    private final Map<String, String> tokens = new HashMap<>();

    private record Reply(int status, String text, JsonNode body) {
        String message() {
            return body.get("message").asText();
        }
    }

    private Reply send(String user, MockHttpServletRequestBuilder request) throws Exception {
        if (!tokens.containsKey(user)) {
            tokens.put(user, json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("username", user, "password", PWD)))).andReturn().getResponse().getContentAsString()).get("token").asText());
        }
        MockHttpServletResponse r = mvc.perform(request.header("Authorization", "Bearer " + tokens.get(user))).andReturn().getResponse();
        String text = r.getContentAsString(StandardCharsets.UTF_8);
        return new Reply(r.getStatus(), text, text.startsWith("{") || text.startsWith("[") ? json.readTree(text) : null);
    }

    private Reply call(String user, String url, Object body) throws Exception {
        return send(user, post(url).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private JsonNode read(String user, String url) throws Exception {
        return ok(send(user, get(url)));
    }

    private static JsonNode ok(Reply r) {
        assertThat(r.status()).as(r.text()).isEqualTo(200);
        return r.body();
    }

    private static void refused(Reply r, String part) {
        assertThat(r.status()).as(r.text()).isEqualTo(400);
        assertThat(r.message()).contains(part);
    }

    private long upload(String user, String type, long owner, String name) throws Exception {
        return ok(send(user, multipart("/api/attachments").file(new MockMultipartFile("file", name, "application/pdf",
                ("%PDF-1.4 " + name).getBytes(StandardCharsets.UTF_8))).param("ownerType", type).param("ownerId", String.valueOf(owner)))).get("id").asLong();
    }

    private GmpEvidenceService.Evidence item(int no, LocalDate from, LocalDate to) {
        return evidence.evidence(from, to).stream().filter(e -> e.itemNo() == no).findFirst().orElseThrow();
    }

    private long id(String sql, Object... args) {
        return db.queryForObject(sql, Long.class, args);
    }

    private long oemA3() {
        return id("select id from partner where code = 'OEM-A3'");
    }

    private String todos(String user) throws Exception {
        return read(user, "/api/dashboard").get("todos").toString();
    }

    private static Map<String, Object> release(List<Long> files) {
        Map<String, Object> m = new HashMap<>(Map.of("decision", "RELEASED", "reportNo", "QC-EV-1", "note", "已核对", "oemReleaseReviewed", true,
                "inspectionPassed", true, "recordsComplete", true, "consistentWithFiling", true, "retainQty", 6, "retainLocation", "A-1", "password", PWD));
        m.put("reportFileIds", files);
        return m;
    }

    @Test
    void marketReleaseKeepsTheInspectionReportFiles() throws Exception {
        LocalDate today = time.today();
        JsonNode b = read("qso1", "/api/quality/queue").get("pendingRelease").get(0);
        long batch = b.get("id").asLong();
        String url = "/api/quality/batches/" + batch;
        JsonNode files = read("qso1", url + "/report-files");
        assertThat(files.get("oem").asBoolean()).isTrue();
        assertThat(files.get("required").asBoolean()).isTrue();
        assertThat(files.get("files").size()).isEqualTo(1);
        assertThat(files.get("files").get(0).get("source").asText()).contains("委托单 " + b.get("sourceNo").asText());
        long onOrder = files.get("files").get(0).get("id").asLong();

        // 没选文件、选了别的单子上的文件都不能放行，批次状态不变
        refused(call("qso1", url + "/market-release", release(null)), "出厂检验报告文件");
        refused(call("qso1", url + "/market-release", release(List.of())), "出厂检验报告文件");
        long other = id("select min(id) from attachment where owner_type = 'MFG_ORDER' and id <> ?", onOrder);
        refused(call("qso1", url + "/market-release", release(List.of(onOrder, other))), "不在批次");
        assertThat(read("qso1", url + "/report-files").get("files").size()).isEqualTo(1);
        assertThat(id("select count(*) from quality_decision where batch_id = ?", batch)).isZero();

        // 批次上补传的也能选；同一个文件重复选只记一次
        long onBatch = upload("qa1", "BATCH", batch, "复检报告.pdf");
        ok(call("qso1", url + "/market-release", release(List.of(onOrder, onBatch, onBatch))));
        long decision = id("select id from quality_decision where batch_id = ?", batch);
        assertThat(id("select report_file_count from quality_decision where id = ?", decision)).isEqualTo(2);
        assertThat(db.queryForList("select f.sha256 from release_file f join attachment a on a.id = f.attachment_id and a.sha256 = f.sha256 where f.decision_id = ?", decision)).hasSize(2);
        assertThat(read("qso1", "/api/quality/queue").get("recent").get(0).get("reportFiles").toString()).contains("复检报告.pdf");
        assertThat(read("qa1", "/api/audit?q=" + b.get("batchNo").asText()).toString()).contains("出厂检验报告文件：").contains("复检报告.pdf");

        // 自查第 13 项：放行时没选的列为问题，V91 以前的只提示人工核对
        assertThat(item(13, today, today).toString()).doesNotContain("没有选出厂检验报告文件").doesNotContain("还没有要求选");
        db.update("update quality_decision set report_file_count = 0 where id = ?", decision);
        assertThat(item(13, today, today).toString()).contains(b.get("batchNo").asText()).contains("没有选出厂检验报告文件");
        db.update("update quality_decision set report_file_count = null where id = ?", decision);
        assertThat(item(13, today, today).toString()).contains("还没有要求选出厂检验报告文件").doesNotContain("放行时没有选");
        db.update("update quality_decision set report_file_count = 2 where id = ?", decision);
    }

    @Test
    void signedContractsGetTheNewTermsConfirmed() throws Exception {
        LocalDate today = time.today();
        List<String> all = List.copyOf(OemContractService.CLAUSES.keySet());
        assertThat(all).contains("STANDARDS", "INCOMING", "LOGISTICS");
        long contract = read("qso1", "/api/oem-contracts").get("contracts").get(0).get("id").asLong();
        String url = "/api/oem-contracts/" + contract;
        upload("purchase1", "OEM_CONTRACT", contract, "合同.pdf");
        refused(call("qso1", url + "/supplement", Map.of("checked", all, "note", "补充协议 1", "password", PWD)), "不能补充确认");

        // 新合同：委托方提供物料的，没选记录由谁保存不能提交
        Map<String, Object> req = new HashMap<>(Map.of("factoryId", oemA3(), "title", "合同", "signedOn", today.toString(), "validFrom", today.toString(),
                "validTo", today.plusYears(1).toString(), "rmSupply", "OEM", "pkSupply", "BRAND",
                "productIds", List.of(id("select id from item where code = 'FG-SER-001'"))));
        long draft = ok(call("purchase1", "/api/oem-contracts", req)).get("id").asLong();
        refused(call("purchase1", "/api/oem-contracts/" + draft + "/submit", Map.of()), "进货查验记录由谁保存");
        req.put("pkSupply", "OEM");
        req.put("recordKeeper", "OEM");
        JsonNode noBrand = ok(call("purchase1", "/api/oem-contracts", req));
        assertThat(noBrand.get("recordKeeper").isNull()).isTrue();   // 物料全部由受托方采购的不涉及
        ok(call("purchase1", "/api/oem-contracts/" + noBrand.get("id").asLong() + "/submit", Map.of()));

        JsonNode signed = ok(call("qso1", url + "/approve", Map.of("checked", all, "password", PWD)));
        assertThat(signed.get("missingClauses").size()).isZero();
        assertThat(todos("qso1")).doesNotContain("OEM_CONTRACT_TERMS");

        // V91 以前签批的合同：缺新增的三项和记录保存方
        db.update("update oem_contract set clauses = 'SCOPE,TERM,QUALITY,PROCUREMENT,INSPECTION,RELEASE,SUPERVISION,RECORDS,RECALL', record_keeper = null where id = ?", contract);
        assertThat(todos("qso1")).contains("OEM_CONTRACT_TERMS").contains("物料和产品的贮存与运输").contains("物料进货查验记录由谁保存");
        assertThat(item(8, today.minusMonths(1), today).level()).isEqualTo("WARN");
        assertThat(item(8, today.minusMonths(1), today).details().toString()).contains("还没确认合同里写了").contains("技术规范和注册备案资料");
        assertThat(item(18, today.minusMonths(1), today).toString()).contains("还没登记进货查验记录由谁保存");

        assertThat(call("purchase1", url + "/supplement", Map.of("checked", all, "note", "补充协议 1", "password", PWD)).status()).isEqualTo(403);
        assertThat(call("qso1", url + "/supplement", Map.of("checked", all, "password", PWD)).message()).contains("请写明依据");
        refused(call("qso1", url + "/supplement", Map.of("checked", List.of("SCOPE", "NOPE"), "note", "补充协议 1", "password", PWD)), "没有新确认的约定事项");
        JsonNode part = ok(call("qso1", url + "/supplement", Map.of("checked", List.of("STANDARDS"), "note", "原合同第 5 条", "password", PWD)));
        assertThat(part.get("missingClauses").size()).isEqualTo(2);
        assertThat(part.get("keeperMissing").asBoolean()).isTrue();
        JsonNode full = ok(call("qso1", url + "/supplement", Map.of("checked", List.of("INCOMING", "LOGISTICS"), "recordKeeper", "BOTH", "note", "补充协议 1", "password", PWD)));
        assertThat(full.get("missingClauses").size()).isZero();
        assertThat(full.get("keeperMissing").asBoolean()).isFalse();
        List<String> checked = new ArrayList<>();
        full.get("checked").forEach(x -> checked.add(x.asText()));
        assertThat(checked).containsExactlyElementsOf(all);
        assertThat(full.get("supplementBy").asText()).isEqualTo("qso1");
        assertThat(todos("qso1")).doesNotContain("OEM_CONTRACT_TERMS");
        assertThat(item(8, today.minusMonths(1), today).details().toString()).doesNotContain("还没确认合同里写了");
        assertThat(item(18, today.minusMonths(1), today).details().toString()).contains("双方各存一份");
        assertThat(read("qa1", "/api/audit?q=" + full.get("contractNo").asText()).toString()).contains("补充确认委托生产合同约定").contains("未登记 → 双方各存一份").contains("原合同第 5 条");
        assertThat(send("qso1", get("/api/reports/oem-contracts")).status()).isEqualTo(200);
    }

    @Test
    void stopNoticeCanBeRegisteredOffline() throws Exception {
        Map<String, Object> mo = db.queryForMap("select mo.id, mo.mo_no, mo.fg_item_id from mfg_order mo where mo.mo_type = 'OEM' and mo.status in ('PLANNED','ISSUED')"
                + " and exists (select 1 from batch b join so_allocation a on a.batch_id = b.id where b.item_id = mo.fg_item_id) order by mo.id limit 1");
        long moId = ((Number) mo.get("id")).longValue();
        String batchNo = db.queryForObject("select b.batch_no from batch b where b.item_id = ? and exists (select 1 from so_allocation a where a.batch_id = b.id) order by b.id limit 1",
                String.class, mo.get("fg_item_id"));
        JsonNode r = ok(call("qso1", "/api/recalls", Map.of("batchNo", batchNo, "reason", "测试停产通知", "password", PWD, "stopProduction", true)));
        String url = "/api/recalls/" + r.get("id").asLong() + "/stop-orders/" + moId + "/notice";
        assertThat(todos("qa1")).contains("RECALL_STOP_ACK");

        Map<String, Object> req = new HashMap<>(Map.of("method", "PHONE", "receiver", "王敏", "notifiedAt", time.now().withNano(0).toString(), "note", "已停线"));
        assertThat(call("prod1", url, req).status()).isEqualTo(403);
        assertThat(call("oem1", url, req).status()).isEqualTo(403);
        refused(call("qa1", url, with(req, "method", "PORTAL")), "受托厂自己操作");
        refused(call("qa1", url, with(req, "notifiedAt", time.now().minusDays(1).withNano(0).toString())), "不能早于召回发起时间");
        refused(call("qa1", url, with(req, "notifiedAt", time.now().plusHours(1).withNano(0).toString())), "不能晚于现在");
        long own = id("select min(id) from mfg_order where mo_type = 'OWN'");
        refused(call("qa1", "/api/recalls/" + r.get("id").asLong() + "/stop-orders/" + own + "/notice", req), "不是这次召回要停产的委托单");

        JsonNode done = ok(call("qa1", url, req));
        JsonNode row = null;
        for (JsonNode o : done.get("stopOrders")) {
            if (o.get("moId").asLong() == moId) {
                row = o;
            }
        }
        assertThat(row).isNotNull();
        assertThat(row.get("methodLabel").asText()).isEqualTo("电话");
        assertThat(row.get("receiver").asText()).isEqualTo("王敏");
        refused(call("qa1", url, req), "已经登记过");
        // 门户看得到是品牌方登记的，不用再确认
        for (JsonNode o : read("oem1", "/api/portal/oem/orders")) {
            if (o.get("id").asLong() == moId) {
                assertThat(o.get("recallStops").get(0).get("offline").asBoolean()).isTrue();
            }
        }
        refused(call("oem1", "/api/portal/oem/orders/" + moId + "/recall-stops/" + r.get("id").asLong() + "/ack", Map.of()), "已确认过");
        assertThat(item(24, time.today(), time.today()).details().toString()).doesNotContain((String) mo.get("mo_no"));
        assertThat(read("qa1", "/api/audit?q=" + mo.get("mo_no")).toString()).contains("登记线下停产通知").contains("王敏");
        assertThat(send("qa1", get("/api/reports/recalls")).status()).isEqualTo(200);
        ok(call("qso1", "/api/recalls/" + r.get("id").asLong() + "/lift-stop", Map.of("reason", "测试结束", "password", PWD)));
        refused(call("qa1", url, req), "没有生效中的停产");
    }

    @Test
    void factoryAuditsRecordSystemAndCapacitySeparately() throws Exception {
        LocalDate today = time.today();
        long a3 = oemA3();
        Map<String, Object> req = new HashMap<>(Map.of("partnerId", a3, "auditDate", today.toString(), "auditType", "ROUTINE", "result", "PASS", "auditor", "张工",
                "nextAuditDate", today.plusYears(1).toString(), "password", PWD));
        refused(call("qa1", "/api/qms/audits", req), "分别填写");
        req.putAll(Map.of("systemResult", "PASS", "systemNote", "批记录齐全", "capacityResult", "CONDITIONAL"));
        refused(call("qa1", "/api/qms/audits", req), "分别填写");
        req.put("capacityNote", "灌装线产能偏紧");
        refused(call("qa1", "/api/qms/audits", req), "不能好于分项");
        req.putAll(Map.of("result", "CONDITIONAL", "findings", "产能不足，已约定排期"));
        JsonNode a = ok(call("qa1", "/api/qms/audits", req));
        assertThat(a.get("capacityResultLabel").asText()).isEqualTo("有条件合格");
        assertThat(a.get("licenseNo").asText()).isEqualTo("示例生产许可证 0003");
        assertThat(item(6, today, today).details().toString()).contains("质量管理体系合格").contains("生产能力有条件合格");

        // 供应商不分体系和产能
        Map<String, Object> supplier = new HashMap<>(req);
        supplier.put("partnerId", id("select id from partner where code = 'SUP-HC'"));
        assertThat(ok(call("qa1", "/api/qms/audits", supplier)).get("systemResultLabel").isNull()).isTrue();
        assertThat(send("qa1", get("/api/reports/supplier-audits")).status()).isEqualTo(200);

        // V91 以前的审核没有分项：提示人工核对；下单以后才审核的要列出来
        db.update("update supplier_audit set system_result = null, capacity_result = null where partner_id = ?", a3);
        assertThat(item(6, today, today).toString()).contains("没有分开记");
        assertThat(item(6, today, today).summary()).contains("家没有分开记体系和产能，请人工核对");
        db.update("update mfg_order set created_at = ? where mo_type = 'OEM' and id = (select x.id from (select min(id) as id from mfg_order where mo_type = 'OEM') x)",
                today.minusDays(300).atStartOfDay());
        db.update("update supplier_audit set audit_date = ? where partner_id = (select factory_id from mfg_order where id = (select min(id) from mfg_order where mo_type = 'OEM'))", today);
        GmpEvidenceService.Evidence before = item(6, today.minusDays(301), today);
        assertThat(before.level()).isEqualTo("WARN");
        assertThat(before.details().toString()).contains("首次委托生产，下单前没有合格的审核记录");
    }

    private static Map<String, Object> with(Map<String, Object> base, String key, Object value) {
        Map<String, Object> m = new HashMap<>(base);
        m.put(key, value);
        return m;
    }
}
