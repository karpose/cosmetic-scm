package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.demo.DemoDataLoader;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.EquipmentStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.domain.TxnType;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.InventoryTodoProvider;
import com.cosmetic.scm.inventory.ScanCheckLogRepository;
import com.cosmetic.scm.inventory.Stock;
import com.cosmetic.scm.inventory.StockRepository;
import com.cosmetic.scm.inventory.StockTxn;
import com.cosmetic.scm.inventory.StockTxnRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.master.WarehouseRepository;
import com.cosmetic.scm.mes.Equipment;
import com.cosmetic.scm.mes.EquipmentRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** V114 WMS 仓储与运输模块完整性（P0/P1/P2）集成测试。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-v114;MODE=MySQL;DB_CLOSE_DELAY=-1")
class V114WmsCompletenessTest {

    private static final String PWD = DemoDataLoader.DEMO_PASSWORD;

    @Autowired MockMvc mvc;
    @Autowired com.cosmetic.scm.audit.AuditRepository auditLogs;
    @Autowired ObjectMapper json;
    @Autowired WarehouseRepository warehouses;
    @Autowired ItemRepository items;
    @Autowired BatchRepository batches;
    @Autowired StockRepository stocks;
    @Autowired StockTxnRepository txns;
    @Autowired EquipmentRepository equipments;
    @Autowired ScanCheckLogRepository scanLogs;
    @Autowired InventoryTodoProvider inventoryTodoProvider;

    private String login(String u) throws Exception {
        String password = "admin".equals(u) ? "Admin@123456" : PWD;
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", u, "password", password))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("token").asText();
    }

    private Warehouse createWarehouse(String token, String code, String name, WarehouseKind kind) throws Exception {
        JsonNode w = json.readTree(mvc.perform(post("/api/warehouses").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "code", code, "name", name, "kind", kind.name(),
                                "address", "广州市白云区测试路 1 号", "contact", "王仓管"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        return warehouses.findById(w.get("id").asLong()).orElseThrow();
    }

    private Batch saveBatch(Item item, String batchNo, BatchStatus status, LocalDate expDate) {
        Batch b = new Batch();
        b.setItemId(item.getId());
        b.setBatchNo(batchNo);
        b.setStatus(status);
        b.setSourceType(SourceType.OPEN);
        b.setSourceNo("OPEN-V114");
        b.setQtyIn(new BigDecimal("100"));
        b.setMfgDate(LocalDate.now().minusMonths(1));
        b.setExpDate(expDate);
        b.setCreatedAt(LocalDateTime.now());
        return batches.save(b);
    }

    private Stock saveStock(Long whId, Batch b, BigDecimal qty) {
        Stock s = new Stock();
        s.setWarehouseId(whId);
        s.setItemId(b.getItemId());
        s.setBatchId(b.getId());
        s.setQty(qty);
        return stocks.save(s);
    }

    @Test
    void p0_warehouseEditDeactivateGuardAndTransferQualityGates() throws Exception {
        String admin = login("admin");
        String wh = login("prod1");
        String qa = login("qa1");

        Warehouse ownA = createWarehouse(admin, "WH-V114-A", "V114自有仓A", WarehouseKind.OWN);
        Warehouse ownB = createWarehouse(admin, "WH-V114-B", "V114自有仓B", WarehouseKind.OWN);
        Warehouse plat = createWarehouse(admin, "WH-V114-P", "V114电商仓", WarehouseKind.PLATFORM);

        Item fg = items.findAll().stream().filter(i -> i.getItemType() == ItemType.FG).findFirst().orElseThrow();
        Batch released = saveBatch(fg, "B-V114-REL", BatchStatus.RELEASED, LocalDate.now().plusYears(1));
        Batch frozen = saveBatch(fg, "B-V114-FRZ", BatchStatus.FROZEN, LocalDate.now().plusYears(1));
        Batch expired = saveBatch(fg, "B-V114-EXP", BatchStatus.RELEASED, LocalDate.now().minusDays(2));
        saveStock(ownA.getId(), released, new BigDecimal("50"));
        saveStock(ownA.getId(), frozen, new BigDecimal("20"));
        saveStock(ownA.getId(), expired, new BigDecimal("10"));

        // 1. 有库存的仓库不能停用
        mvc.perform(put("/api/warehouses/" + ownA.getId()).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "code", ownA.getCode(), "name", ownA.getName(), "kind", "OWN",
                                "active", false, "address", "新地址", "contact", "李四"))))
                .andExpect(status().isBadRequest());

        // 2. 空仓可以停用，且停用后不能调入
        mvc.perform(put("/api/warehouses/" + ownB.getId()).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "code", ownB.getCode(), "name", ownB.getName(), "kind", "OWN",
                                "active", false, "address", "停用仓地址", "contact", "赵五"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.address").value("停用仓地址"));

        mvc.perform(post("/api/inventory-docs/transfer").header("Authorization", "Bearer " + wh)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "fromWarehouseId", ownA.getId(), "toWarehouseId", ownB.getId(),
                                "reason", "调入停用仓应拦截",
                                "lines", List.of(Map.of("batchId", released.getId(), "qty", 5))))))
                .andExpect(status().isBadRequest());

        // 重新启用 ownB
        mvc.perform(put("/api/warehouses/" + ownB.getId()).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "code", ownB.getCode(), "name", ownB.getName(), "kind", "OWN", "active", true))))
                .andExpect(status().isOk());

        // 3. 冻结/过期批次禁止调入电商仓
        mvc.perform(post("/api/inventory-docs/transfer").header("Authorization", "Bearer " + wh)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "fromWarehouseId", ownA.getId(), "toWarehouseId", plat.getId(),
                                "reason", "冻结品调电商应拦截",
                                "lines", List.of(Map.of("batchId", frozen.getId(), "qty", 5))))))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/inventory-docs/transfer").header("Authorization", "Bearer " + wh)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "fromWarehouseId", ownA.getId(), "toWarehouseId", plat.getId(),
                                "reason", "过期品调电商应拦截",
                                "lines", List.of(Map.of("batchId", expired.getId(), "qty", 5))))))
                .andExpect(status().isBadRequest());

        // 4. 仓库角色不能把冻结品移仓，质量角色可以移至自有仓
        mvc.perform(post("/api/inventory-docs/transfer").header("Authorization", "Bearer " + wh)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "fromWarehouseId", ownA.getId(), "toWarehouseId", ownB.getId(),
                                "reason", "仓管移冻结品应拦截",
                                "lines", List.of(Map.of("batchId", frozen.getId(), "qty", 5))))))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/inventory-docs/transfer").header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "fromWarehouseId", ownA.getId(), "toWarehouseId", ownB.getId(),
                                "reason", "质量隔离移仓",
                                "lines", List.of(Map.of("batchId", frozen.getId(), "qty", 5))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
    }

    @Test
    void p0_twoStepAdjustSoDAutoDeviationScrapAndAttachments() throws Exception {
        String admin = login("admin");
        String wh = login("prod1");
        String qa = login("qa1");

        Warehouse whAdj = createWarehouse(admin, "WH-V114-ADJ", "V114盘点仓", WarehouseKind.OWN);
        Item fg = items.findAll().stream().filter(i -> i.getItemType() == ItemType.FG).findFirst().orElseThrow();
        Batch b = saveBatch(fg, "B-V114-ADJ", BatchStatus.RELEASED, LocalDate.now().plusYears(1));
        saveStock(whAdj.getId(), b, new BigDecimal("100"));

        // 1. 仓管提交待复核盘点（盘亏 10 件），此时库存不变
        JsonNode pending = json.readTree(mvc.perform(post("/api/inventory-docs/adjust").header("Authorization", "Bearer " + wh)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "warehouseId", whAdj.getId(),
                                "reason", "月底循环盘点发现差异",
                                "submitForApproval", true,
                                "lines", List.of(Map.of("batchId", b.getId(), "countedQty", 90))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andReturn().getResponse().getContentAsString());
        long docId = pending.get("id").asLong();
        assertThat(stocks.findByBatchId(b.getId()).stream().filter(s -> s.getWarehouseId().equals(whAdj.getId())).findFirst().orElseThrow().getQty())
                .isEqualByComparingTo("100");

        // 2. 职责分离：制单人自己不能复核
        mvc.perform(post("/api/inventory-docs/" + docId + "/approve").header("Authorization", "Bearer " + wh)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("note", "自审应被拒"))))
                .andExpect(status().isBadRequest());

        // 3. QA 复核通过并勾选盘亏自动立偏差 → 库存扣减至 90 且生成 deviationId
        JsonNode approved = json.readTree(mvc.perform(post("/api/inventory-docs/" + docId + "/approve").header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("note", "已核实盘点表", "createDeviationOnLoss", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.deviationId").isNumber())
                .andExpect(jsonPath("$.deviationNo").isNotEmpty())
                .andReturn().getResponse().getContentAsString());
        var audit = auditLogs.findFirstByActionOrderByIdDesc("登记偏差").orElseThrow();
        assertThat(audit.getTarget()).isEqualTo(approved.get("deviationNo").asText());
        assertThat(audit.getDetail()).contains("盘亏", pending.get("docNo").asText()).doesNotContain("温湿度超限");
        assertThat(stocks.findByBatchId(b.getId()).stream().filter(s -> s.getWarehouseId().equals(whAdj.getId())).findFirst().orElseThrow().getQty())
                .isEqualByComparingTo("90");

        // 4. 驳回路径不改动库存
        JsonNode pending2 = json.readTree(mvc.perform(post("/api/inventory-docs/adjust").header("Authorization", "Bearer " + wh)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "warehouseId", whAdj.getId(),
                                "reason", "误盘提交",
                                "submitForApproval", true,
                                "lines", List.of(Map.of("batchId", b.getId(), "countedQty", 80))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        mvc.perform(post("/api/inventory-docs/" + pending2.get("id").asLong() + "/reject").header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("note", "漏盘B货架，退回重盘"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
        assertThat(stocks.findByBatchId(b.getId()).stream().filter(s -> s.getWarehouseId().equals(whAdj.getId())).findFirst().orElseThrow().getQty())
                .isEqualByComparingTo("90");

        // 5. 报废记录销毁方式与监销人 + INV_DOC 附件挂载
        JsonNode scrap = json.readTree(mvc.perform(post("/api/inventory-docs/scrap").header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "warehouseId", whAdj.getId(),
                                "reason", "外包装压损报废",
                                "password", PWD,
                                "disposalMethod", "委外焚烧销毁",
                                "witnessName", "陈监销",
                                "lines", List.of(Map.of("batchId", b.getId(), "qty", 10))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.disposalMethod").value("委外焚烧销毁"))
                .andExpect(jsonPath("$.witnessName").value("陈监销"))
                .andReturn().getResponse().getContentAsString());

        mvc.perform(multipart("/api/attachments")
                        .file(new MockMultipartFile("file", "scrap-proof.pdf", "application/pdf", "%PDF-1.4 scrap".getBytes()))
                        .param("ownerType", "INV_DOC")
                        .param("ownerId", String.valueOf(scrap.get("id").asLong()))
                        .header("Authorization", "Bearer " + qa))
                .andExpect(status().isOk());
    }

    @Test
    void p0_p1_stockLocationAreaExcursionNarrowingAndEquipmentGuard() throws Exception {
        String admin = login("admin");
        String wh = login("prod1");
        String qa = login("qa1");

        Warehouse whEnv = createWarehouse(admin, "WH-V114-ENV", "V114温控仓", WarehouseKind.OWN);
        Item fg = items.findAll().stream().filter(i -> i.getItemType() == ItemType.FG).findFirst().orElseThrow();
        Batch bIn = saveBatch(fg, "B-V114-INAREA", BatchStatus.RELEASED, LocalDate.now().plusYears(1));
        Batch bOut = saveBatch(fg, "B-V114-OTHER", BatchStatus.RELEASED, LocalDate.now().plusYears(1));
        Stock sIn = saveStock(whEnv.getId(), bIn, new BigDecimal("40"));
        saveStock(whEnv.getId(), bOut, new BigDecimal("60"));

        // 1. 创建一个校准已过期的监测设备，绑定到贮存区域 → 录入应被拦截
        Equipment eq = new Equipment();
        eq.setCode("EQ-V114-TH1");
        eq.setName("V114温湿度记录仪");
        eq.setStatus(EquipmentStatus.IN_USE);
        eq.setNeedsCalibration(true);
        eq.setNextDue(LocalDate.now().minusDays(3));
        eq.setCreatedBy("admin");
        eq.setCreatedAt(LocalDateTime.now());
        eq = equipments.save(eq);

        JsonNode area = json.readTree(mvc.perform(post("/api/storage-env/areas").header("Authorization", "Bearer " + qa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.ofEntries(
                                Map.entry("code", "AREA-V114-01"),
                                Map.entry("name", "V114阴凉A区"),
                                Map.entry("kind", "WAREHOUSE"),
                                Map.entry("warehouseId", whEnv.getId()),
                                Map.entry("tempMin", 10),
                                Map.entry("tempMax", 25),
                                Map.entry("rhMin", 30),
                                Map.entry("rhMax", 70),
                                Map.entry("dailyRequired", true),
                                Map.entry("monitorFrom", LocalDate.now().minusDays(5).toString()),
                                Map.entry("equipmentId", eq.getId())))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.equipmentOverdue").value(true))
                .andExpect(jsonPath("$.missingDays7").value(5))
                .andReturn().getResponse().getContentAsString());
        long areaId = area.get("id").asLong();

        // 过期设备拦截录入
        mvc.perform(post("/api/storage-env/areas/" + areaId + "/records").header("Authorization", "Bearer " + wh)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "recordedAt", LocalDateTime.now().minusMinutes(10).withSecond(0).withNano(0).toString(),
                                "temp", 30, "rh", 50))))
                .andExpect(status().isBadRequest());

        // 校准恢复有效后，将 sIn 指派到该贮存区域并录入一条超限记录
        eq.setNextDue(LocalDate.now().plusMonths(6));
        equipments.save(eq);

        mvc.perform(put("/api/stock/" + sIn.getId() + "/location").header("Authorization", "Bearer " + wh)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("storageAreaId", areaId, "binCode", "A-01-02"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.storageAreaId").value(areaId))
                .andExpect(jsonPath("$.binCode").value("A-01-02"));

        JsonNode rec = json.readTree(mvc.perform(post("/api/storage-env/areas/" + areaId + "/records").header("Authorization", "Bearer " + wh)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "recordedAt", LocalDateTime.now().minusMinutes(10).withSecond(0).withNano(0).toString(),
                                "temp", 31, "rh", 50))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.inRange").value(false))
                .andExpect(jsonPath("$.device").value("EQ-V114-TH1"))
                .andReturn().getResponse().getContentAsString());
        long excursionId = rec.get("excursionId").asLong();

        // 超限影响批次应精准收敛为仅包含 B-V114-INAREA（不包含 B-V114-OTHER）
        mvc.perform(get("/api/storage-env/excursions/" + excursionId).header("Authorization", "Bearer " + qa))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.affected.length()").value(1))
                .andExpect(jsonPath("$.affected[0].batchNo").value("B-V114-INAREA"));

        // ENV_EXCURSION 附件挂载 + /api/storage-env/config
        mvc.perform(multipart("/api/attachments")
                        .file(new MockMultipartFile("file", "env.pdf", "application/pdf", "%PDF-1.4 env".getBytes()))
                        .param("ownerType", "ENV_EXCURSION")
                        .param("ownerId", String.valueOf(excursionId))
                        .header("Authorization", "Bearer " + qa))
                .andExpect(status().isOk());

        mvc.perform(get("/api/storage-env/config").header("Authorization", "Bearer " + qa))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mergeHours").isNumber());
    }

    @Test
    void p0_p1_stockCheckScopeMaterialAdminAndTransportInTransitTransferStats() throws Exception {
        String admin = login("admin");
        String wh = login("prod1");
        String qa = login("qa1");

        Warehouse whChk = createWarehouse(admin, "WH-V114-CHK", "V114巡检仓", WarehouseKind.OWN);
        Warehouse whDst = createWarehouse(admin, "WH-V114-DST", "V114调入仓", WarehouseKind.OWN);
        Item rm = items.findAll().stream().filter(i -> i.getItemType() == ItemType.RM).findFirst().orElseThrow();
        Item fg = items.findAll().stream().filter(i -> i.getItemType() == ItemType.FG).findFirst().orElseThrow();
        Batch bRm = saveBatch(rm, "B-V114-RM1", BatchStatus.RELEASED, LocalDate.now().plusMonths(12));
        Batch bFg = saveBatch(fg, "B-V114-FG1", BatchStatus.RELEASED, LocalDate.now().plusMonths(12));
        saveStock(whChk.getId(), bRm, new BigDecimal("25"));
        saveStock(whChk.getId(), bFg, new BigDecimal("30"));

        // 1. 定期检查支持 MATERIAL 范围，且 ADMIN 角色可以登记
        mvc.perform(get("/api/stock-checks/warehouses/" + whChk.getId() + "/batches")
                        .param("scope", "MATERIAL")
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].batchNo").value("B-V114-RM1"));

        JsonNode chk = json.readTree(mvc.perform(post("/api/stock-checks").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "warehouseId", whChk.getId(),
                                "checkedOn", LocalDate.now().toString(),
                                "scope", "ALL",
                                "lines", List.of(
                                        Map.of("batchId", bRm.getId(), "result", "NORMAL"),
                                        Map.of("batchId", bFg.getId(), "result", "NORMAL"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scope").value("ALL"))
                .andReturn().getResponse().getContentAsString());

        mvc.perform(multipart("/api/attachments")
                        .file(new MockMultipartFile("file", "chk.pdf", "application/pdf", "%PDF-1.4 chk".getBytes()))
                        .param("ownerType", "STOCK_CHECK")
                        .param("ownerId", String.valueOf(chk.get("id").asLong()))
                        .header("Authorization", "Bearer " + qa))
                .andExpect(status().isOk());

        // 2. 仓间调拨 → 运输在途登记 → 到达签收 → 承运商统计
        JsonNode trDoc = json.readTree(mvc.perform(post("/api/inventory-docs/transfer").header("Authorization", "Bearer " + wh)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "fromWarehouseId", whChk.getId(), "toWarehouseId", whDst.getId(),
                                "reason", "跨仓补货调拨",
                                "lines", List.of(Map.of("batchId", bFg.getId(), "qty", 10))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long trId = trDoc.get("id").asLong();

        mvc.perform(get("/api/transport/candidates")
                        .param("direction", "TRANSFER")
                        .header("Authorization", "Bearer " + wh))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.docId==" + trId + ")]").isNotEmpty());

        Map<String, Object> createTr = new LinkedHashMap<>();
        createTr.put("direction", "TRANSFER");
        createTr.put("docIds", List.of(trId));
        createTr.put("mode", "COLD_CHAIN");
        createTr.put("carrier", "V114顺丰冷运");
        createTr.put("waybillNo", "SF-V114-001");
        createTr.put("shippedAt", LocalDateTime.now().minusHours(2).withSecond(0).withNano(0).toString());
        createTr.put("tempMonitored", false);
        createTr.put("damaged", false);
        createTr.put("inTransit", true);

        JsonNode inTransitRec = json.readTree(mvc.perform(post("/api/transport/records").header("Authorization", "Bearer " + wh)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(createTr)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_TRANSIT"))
                .andExpect(jsonPath("$.direction").value("TRANSFER"))
                .andReturn().getResponse().getContentAsString());
        long recId = inTransitRec.get("id").asLong();

        Map<String, Object> deliverBody = new LinkedHashMap<>();
        deliverBody.put("deliveredAt", LocalDateTime.now().minusMinutes(5).withSecond(0).withNano(0).toString());
        deliverBody.put("tempMonitored", true);
        deliverBody.put("tempLow", new BigDecimal("12.0"));
        deliverBody.put("tempHigh", new BigDecimal("18.5"));
        deliverBody.put("damaged", false);

        mvc.perform(post("/api/transport/records/" + recId + "/deliver").header("Authorization", "Bearer " + wh)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(deliverBody)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELIVERED"))
                .andExpect(jsonPath("$.conforming").value(true));

        mvc.perform(get("/api/transport/carrier-stats").header("Authorization", "Bearer " + qa))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.carrier=='V114顺丰冷运')].deliveredCount").value(1));
    }

    @Test
    void p1_scanPersistenceReportsAndInventoryTodos() throws Exception {
        String admin = login("admin");
        String wh = login("prod1");

        // 1. 扫码核对独立表落库 + 批量状态查询
        Item fg = items.findAll().stream().filter(i -> i.getItemType() == ItemType.FG).findFirst().orElseThrow();
        Batch bScan = saveBatch(fg, "B-V114-SCAN", BatchStatus.RELEASED, LocalDate.now().plusYears(1));
        mvc.perform(post("/api/scan/checks").header("Authorization", "Bearer " + wh)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "refType", "SO", "refNo", "SO-V114-999",
                                "expected", List.of(bScan.getBatchNo()),
                                "scanned", List.of(bScan.getBatchNo())))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passed").value(true));
        assertThat(scanLogs.findByRefTypeAndRefNoInOrderByIdDesc("SO", List.of("SO-V114-999"))).hasSize(1);

        mvc.perform(get("/api/scan/status")
                        .param("refType", "SO")
                        .param("refNos", "SO-V114-999")
                        .header("Authorization", "Bearer " + wh))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$['SO-V114-999'].passed").value(true));

        // 2. 仓储报表导出（stock-txns & stock-summary）
        mvc.perform(get("/api/reports/stock-txns").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk());
        mvc.perform(get("/api/reports/stock-summary").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk());

        // 3. 仓储待办：已过期未冻结 + 退货隔离区滞留 > 7 天 + 待复核盘点
        Warehouse retWh = warehouses.findAll().stream().filter(w -> w.getKind() == WarehouseKind.RETURN).findFirst()
                .orElseGet(() -> {
                    Warehouse rw = new Warehouse();
                    rw.setCode("WH-V114-RET");
                    rw.setName("V114退货隔离区");
                    rw.setKind(WarehouseKind.RETURN);
                    rw.setActive(true);
                    return warehouses.save(rw);
                });
        Batch bExp = saveBatch(fg, "B-V114-EXPTODO", BatchStatus.RELEASED, LocalDate.now().minusDays(5));
        Warehouse own = warehouses.findAll().stream().filter(w -> w.getKind() == WarehouseKind.OWN && w.isActive()).findFirst().orElseThrow();
        saveStock(own.getId(), bExp, new BigDecimal("8"));

        Batch bRet = saveBatch(fg, "B-V114-RETTODO", BatchStatus.QUARANTINE, LocalDate.now().plusMonths(6));
        saveStock(retWh.getId(), bRet, new BigDecimal("3"));
        StockTxn oldIn = new StockTxn();
        oldIn.setWarehouseId(retWh.getId());
        oldIn.setBatchId(bRet.getId());
        oldIn.setTxnType(TxnType.RETURN_IN);
        oldIn.setQtyDelta(new BigDecimal("3"));
        oldIn.setRefNo("RET-V114-OLD");
        oldIn.setOperator("prod1");
        oldIn.setCreatedAt(LocalDateTime.now().minusDays(10));
        txns.save(oldIn);

        var todos = inventoryTodoProvider.todos();
        assertThat(todos).anyMatch(t -> "EXPIRED_UNFROZEN_STOCK".equals(t.kind()) && "B-V114-EXPTODO".equals(t.title()));
        assertThat(todos).anyMatch(t -> "RETURN_ZONE_OVERDUE".equals(t.kind()) && "B-V114-RETTODO".equals(t.title()));
    }
}
