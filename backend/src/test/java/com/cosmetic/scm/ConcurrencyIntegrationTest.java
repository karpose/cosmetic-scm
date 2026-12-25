package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.SupplyMode;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.InventoryService;
import com.cosmetic.scm.inventory.StockRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterService;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.production.ProductionService;
import com.cosmetic.scm.purchase.PurchaseService;
import com.cosmetic.scm.qms.RetainSampleRepository;
import com.cosmetic.scm.qms.RetainService;
import com.cosmetic.scm.sales.SalesService;
import com.cosmetic.scm.support.BusinessTime;
import com.cosmetic.scm.support.MySqlTestDb;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * 同一操作同时发多次：按钮连点、网络重试都会造成。业务结果必须只生效一次。
 * 这些用例不能回滚，用独立的内存库，不影响其它测试类依赖的示例数据。
 * CI 的“MySQL 并发测试”任务把这个类换到 MySQL 8 上再跑一遍（{@link MySqlTestDb}）。
 */
@Tag("mysql")
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-race;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=20000")
class ConcurrencyIntegrationTest {

    private static final int THREADS = 8;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        MySqlTestDb.register(registry, "scm_race");
    }

    @Autowired PlmSteps plm;
    @Autowired ProductionService production;
    @Autowired PurchaseService purchases;
    @Autowired com.cosmetic.scm.purchase.ReceiptCheckService receiptChecks;
    @Autowired com.cosmetic.scm.keymaterial.KeyMaterialService keyMaterials;
    @Autowired com.cosmetic.scm.keymaterial.RawSampleService rawSamples;
    @Autowired RetainService retains;
    @Autowired RetainSampleRepository samples;
    @Autowired SalesService sales;
    @Autowired InventoryService inventory;
    @Autowired StockRepository stocks;
    @Autowired BatchRepository batches;
    @Autowired MfgOrderRepository orders;
    @Autowired ItemRepository items;
    @Autowired PartnerRepository partners;
    @Autowired MasterService master;
    @Autowired com.cosmetic.scm.master.MasterImportService imports;
    @Autowired com.cosmetic.scm.inventory.OpeningStockService opening;
    @Autowired com.cosmetic.scm.security.UserRepository users;
    @Autowired com.cosmetic.scm.dealer.DealerService dealers;
    @Autowired com.cosmetic.scm.dealer.DealerOrderRepository dealerOrders;
    @Autowired com.cosmetic.scm.salesreturn.ReturnService returnService;
    @Autowired com.cosmetic.scm.salesreturn.SalesReturnLineRepository returnLines;
    @Autowired com.cosmetic.scm.recall.RecallService recalls;
    @Autowired com.cosmetic.scm.recall.RecallRepository recallRepo;
    @Autowired com.cosmetic.scm.serial.SerialService serials;
    @Autowired com.cosmetic.scm.serial.SerialCodeRepository serialCodes;
    @Autowired com.cosmetic.scm.integration.IntegrationService integration;
    @Autowired com.cosmetic.scm.integration.ChannelOrderRepository channelOrders;
    @Autowired com.cosmetic.scm.plm.FormulaService formulas;
    @Autowired com.cosmetic.scm.plm.FormulaVersionRepository formulaVersions;
    @Autowired com.cosmetic.scm.plm.FilingService filings;
    @Autowired com.cosmetic.scm.plm.ProductFilingRepository filingRepo;
    @Autowired com.cosmetic.scm.qms.DeviationService deviations;
    @Autowired com.cosmetic.scm.qms.DeviationRepository deviationRepo;
    @Autowired com.cosmetic.scm.qms.CapaRepository capaRepo;
    @Autowired com.cosmetic.scm.quality.QualityService quality;
    @Autowired com.cosmetic.scm.purchase.PurchaseRuleService purchaseRules;
    @Autowired com.cosmetic.scm.purchase.PurchaseRuleRepository ruleRepo;
    @Autowired com.cosmetic.scm.purchase.PoApprovalService poApprovals;
    @Autowired com.cosmetic.scm.purchase.PoChangeService poChanges;
    @Autowired com.cosmetic.scm.purchase.PoChangeRepository poChangeRepo;
    @Autowired com.cosmetic.scm.master.WarehouseRepository warehouses;
    @Autowired SupplierSteps supplierSteps;
    @Autowired com.cosmetic.scm.production.MfgIssueRepository issues;
    @Autowired com.cosmetic.scm.production.OemReceiptService oemReceipts;
    @Autowired com.cosmetic.scm.production.OemCountService oemCounts;
    @Autowired com.cosmetic.scm.approvedlist.ApprovedMaterialService approvedMaterials;
    @Autowired com.cosmetic.scm.approvedlist.ApprovedMaterialRepository approvedEntries;

    /** 同时跑 THREADS 次，返回成功次数；业务拒绝和并发冲突都算失败，其它异常直接让测试失败。 */
    private int race(String user, java.util.function.IntFunction<Object> action) throws Exception {
        return race(user, List.of(), action);
    }

    /** 同上，带角色（如要录销售单价的出库）。 */
    private int race(String user, List<String> roles, java.util.function.IntFunction<Object> action) throws Exception {
        var authorities = roles.stream().map(org.springframework.security.core.authority.SimpleGrantedAuthority::new).toList();
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            int n = i;
            Callable<Boolean> task = () -> {
                SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, authorities));
                start.await();
                try {
                    action.apply(n);
                    return true;
                } catch (com.cosmetic.scm.common.BizException | org.springframework.dao.ConcurrencyFailureException
                         | org.springframework.dao.DataIntegrityViolationException e) {
                    return false;
                } finally {
                    SecurityContextHolder.clearContext();
                }
            };
            results.add(pool.submit(task));
        }
        start.countDown();
        int ok = 0;
        for (Future<Boolean> f : results) {
            if (f.get()) {
                ok++;
            }
        }
        pool.shutdown();
        return ok;
    }

    private Item item(String code) {
        return items.findAll().stream().filter(i -> code.equals(i.getCode())).findFirst().orElseThrow();
    }

    private Partner oem() {
        return partners.findAll().stream().filter(p -> p.getKind() == PartnerKind.OEM).findFirst().orElseThrow();
    }

    private Long mainWarehouse() {
        SecurityContextHolder.clearContext();
        return master.listWarehouses().stream().filter(w -> "WH-MAIN".equals(w.code())).findFirst().orElseThrow().id();
    }

    private ProductionService.MoView newOrder() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("prod1", null, List.of()));
        try {
            return production.create(new ProductionService.CreateMoReq(oem().getId(), item("FG-SER-001").getId(), BigDecimal.TEN, null));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private BigDecimal mainOnHand(String code) {
        Long id = item(code).getId();
        Long warehouseId = mainWarehouse();
        return stocks.findAll().stream()
                .filter(s -> s.getItemId().equals(id) && s.getWarehouseId().equals(warehouseId))
                .map(s -> s.getQty()).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private void as(String user, Runnable r) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        try {
            r.run();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Autowired com.cosmetic.scm.qms.RecordManagementService recordManagement;
    @Autowired com.cosmetic.scm.common.TimeProvider recordTime;

    @Test
    void accessReviewCanOnlyBeVoidedOnce() throws Exception {
        Long[] id = new Long[1];
        as("admin", () -> id[0] = recordManagement.review(new com.cosmetic.scm.qms.RecordManagementService.ReviewReq(
                recordTime.today(), "内部账号", false, null, "无需调整")).getId());
        assertThat(race("admin", i -> {
            recordManagement.voidReview(id[0], new com.cosmetic.scm.qms.RecordManagementService.VoidReq("误登" + i));
            return id[0];
        })).isEqualTo(1);
    }

    @Autowired com.cosmetic.scm.plm.RawMaterialService rawMaterials;

    /** 登记按生产商和规格查重，签批会停用同一来源的旧资料：都先锁原料行，同时点只成功一次。 */
    @Test
    void rawMaterialProfileIsRegisteredAndApprovedOnlyOnce() throws Exception {
        Long itemId = item("RM-HA-003").getId();
        Long[] id = new Long[1];
        assertThat(race("purchase1", i -> id[0] = rawMaterials.register(itemId, new com.cosmetic.scm.plm.RawMaterialService.RegisterReq(
                com.cosmetic.scm.domain.RawMaterialKind.SINGLE, "并发生产商", null, null, null, null, null, List.of())).id())).isEqualTo(1);
        as("purchase1", () -> plm.attach(com.cosmetic.scm.domain.OwnerType.RAW_MATERIAL, id[0]));
        assertThat(race("qso1", i -> rawMaterials.approve(itemId, id[0], new com.cosmetic.scm.plm.RawMaterialService.ApproveReq("Demo@12345")))).isEqualTo(1);
        assertThat(race("qso1", i -> rawMaterials.retire(itemId, id[0], new com.cosmetic.scm.plm.RawMaterialService.RetireReq("停用" + i, "Demo@12345")))).isEqualTo(1);
    }

    @Autowired com.cosmetic.scm.plm.ProductSpecService productSpecs;
    @Autowired com.cosmetic.scm.plm.ProductStandardService productStandards;

    /** 登记执行的标准先锁成品再查重；关联规格锁两个成品：同时点都只成功一次。 */
    @Test
    void productStandardAndSpecLinkHappenOnlyOnce() throws Exception {
        Long[] id = new Long[5];
        as("admin", () -> {
            id[0] = master.createItem(new com.cosmetic.scm.master.MasterDtos.ItemReq("RACE-PS-RM", "并发原料", com.cosmetic.scm.domain.ItemType.RM, "g", null, null, false, 36, null, null, true, null, null)).getId();
            id[1] = master.createItem(new com.cosmetic.scm.master.MasterDtos.ItemReq("RACE-PS-30", "并发成品", com.cosmetic.scm.domain.ItemType.FG, "瓶", null, null, false, 36, "备案RACE-PS", new BigDecimal("30"), true, null, null)).getId();
            id[2] = master.createItem(new com.cosmetic.scm.master.MasterDtos.ItemReq("RACE-PS-60", "并发成品大", com.cosmetic.scm.domain.ItemType.FG, "瓶", null, null, false, 36, null, new BigDecimal("60"), true, null, null)).getId();
            master.saveBom(id[1], new com.cosmetic.scm.master.MasterDtos.BomReq(List.of(new com.cosmetic.scm.master.MasterDtos.BomLineReq(id[0], BigDecimal.ONE, SupplyMode.BRAND))));
        });
        plm.approveFirst();
        Long v = formulaVersions.findByFgItemIdOrderByVersionNoDesc(id[1]).get(0).getId();
        var sensory = new com.cosmetic.scm.plm.ProductStandardService.LineReq(com.cosmetic.scm.domain.StandardSection.SENSORY, "颜色", null, null, null, "无色", List.of(), null);
        var micro = new com.cosmetic.scm.plm.ProductStandardService.LineReq(com.cosmetic.scm.domain.StandardSection.MICRO_CHEM, "微生物", null, null, null, "符合",
                List.of(com.cosmetic.scm.domain.ControlMeasure.BATCH_TEST), null);
        assertThat(race("qa1", i -> id[3] = productStandards.create(new com.cosmetic.scm.plm.ProductStandardService.CreateReq(id[1], v,
                List.of(new com.cosmetic.scm.plm.ProductStandardService.IngredientReq(id[0], "保湿")), "混合", List.of(sensory, micro), "涂抹", null, "阴凉", 36, null, "首版")).id())).isEqualTo(1);
        assertThat(race("qso1", i -> productStandards.approve(id[3], new com.cosmetic.scm.plm.ProductStandardService.ApproveReq("Demo@12345")))).isEqualTo(1);
        assertThat(race("qso1", i -> {
            productSpecs.link(id[1], new com.cosmetic.scm.plm.ProductSpecService.LinkReq(id[2], "同一备案", "Demo@12345"));
            return true;
        })).isEqualTo(1);
        // 主规格登记备案完成时，编号要同步到刚关联的规格
        assertThat(items.findById(id[2]).orElseThrow().getFilingNo()).isEqualTo("备案RACE-PS");
    }

    @Autowired com.cosmetic.scm.staff.StaffService staffService;
    @Autowired com.cosmetic.scm.staff.TrainingService trainingService;

    @Test
    void healthCheckAndTrainingPlanAreRegisteredOnlyOnce() throws Exception {
        var today = recordTime.today();
        Long[] ids = new Long[3];
        as("qa1", () -> {
            ids[0] = staffService.create(new com.cosmetic.scm.staff.StaffService.StaffReq("RACE-01", "并发人员", null, null, "并发岗位", true, today, today)).id();
            ids[1] = trainingService.createPlan(new com.cosmetic.scm.staff.TrainingService.PlanReq(today.getYear() + 1)).id();
        });
        // 同一天的健康检查只留一条，作废也只成功一次
        assertThat(race("qa1", i -> ids[2] = staffService.registerHealth(ids[0],
                new com.cosmetic.scm.staff.StaffService.HealthReq(today, null, "机构" + i, null, true, null)).id())).isEqualTo(1);
        assertThat(race("qa1", i -> staffService.voidHealth(ids[0], ids[2], new com.cosmetic.scm.staff.StaffService.VoidReq("误登" + i)))).isEqualTo(1);
        // 同一份计划只能提交一次；同一年只能有一份
        as("qa1", () -> trainingService.addItem(ids[1], new com.cosmetic.scm.staff.TrainingService.ItemReq(com.cosmetic.scm.domain.TrainingKind.ONBOARD,
                com.cosmetic.scm.domain.TrainingCategory.SKILL, "上岗培训", "新入职人员", null, BigDecimal.ONE)));
        assertThat(race("qa1", i -> trainingService.submit(ids[1]))).isEqualTo(1);
        assertThat(race("qa1", i -> trainingService.createPlan(new com.cosmetic.scm.staff.TrainingService.PlanReq(today.getYear() - 1)))).isEqualTo(1);
    }

    @Autowired com.cosmetic.scm.complaint.ComplaintService complaintService;
    @Autowired com.cosmetic.scm.complaint.VigilanceStaffService vigilanceStaff;
    @Autowired com.cosmetic.scm.qms.CauseCheckService causeChecks;
    @Autowired com.cosmetic.scm.plm.ConsistencyReviewService consistency;
    @Autowired com.cosmetic.scm.plm.ConsistencyReviewRepository consistencyReviews;

    @Test
    void complaintStepsAndCauseCheckTakeEffectOnlyOnce() throws Exception {
        var today = recordTime.today();
        // 同一人同一职责只留一条在任
        assertThat(race("admin", i -> vigilanceStaff.assign(new com.cosmetic.scm.complaint.VigilanceStaffService.StaffReq(
                com.cosmetic.scm.domain.VigilanceDuty.ADVERSE, "qso1", "知识" + i, today)))).isEqualTo(1);
        Long[] ids = new Long[2];
        Long fg = items.findAll().stream().filter(x -> x.getItemType() == com.cosmetic.scm.domain.ItemType.FG).findFirst().orElseThrow().getId();
        as("qa1", () -> ids[0] = complaintService.create(new com.cosmetic.scm.complaint.ComplaintService.ComplaintReq(today, "电话", null, "并发", fg, null,
                com.cosmetic.scm.domain.ComplaintCategory.ADVERSE, com.cosmetic.scm.domain.Severity.SERIOUS, "并发测试")).id());
        // 同一件投诉同时启动自查，只生成一次；提交、批准各成功一次
        assertThat(race("qa1", i -> ids[1] = causeChecks.createFromComplaint(ids[0],
                new com.cosmetic.scm.qms.CauseCheckService.FromComplaintReq("原因" + i, "控制")).id())).isEqualTo(1);
        as("qa1", () -> causeChecks.save(ids[1], new com.cosmetic.scm.qms.CauseCheckService.ContentReq("控制", "方案",
                java.util.Set.of(com.cosmetic.scm.domain.CauseCheckAspect.MATERIAL), "问题", "评价", "措施")));
        assertThat(race("qa1", i -> causeChecks.submit(ids[1]))).isEqualTo(1);
        assertThat(race("qso1", i -> causeChecks.approve(ids[1], new com.cosmetic.scm.qms.CauseCheckService.SignReq("Demo@12345")))).isEqualTo(1);
    }

    @Test
    void bomImportDryRunWritesNothingAndValidApplies() {
        // 这条要真实的独立事务才能验证回滚，所以放在不套事务的这个类里
        as("admin", () -> {
            Item fg = master.createItem(new com.cosmetic.scm.master.MasterDtos.ItemReq("FG-DRY", "预检成品", com.cosmetic.scm.domain.ItemType.FG, "瓶", null, null,
                    false, 36, null, new BigDecimal("30"), true, null, null));
            var rows = List.of(new com.cosmetic.scm.master.MasterImportService.BomImportRow("FG-DRY", "RM-GLY-002", new BigDecimal("0.001"), SupplyMode.BRAND));
            var dry = imports.importBoms(new com.cosmetic.scm.master.MasterImportService.BomImportReq(rows, true));
            assertThat(dry.errors()).isEmpty();
            assertThat(dry.created()).isEqualTo(1);
            assertThat(dry.applied()).isFalse();
            assertThat(master.bomLines(fg.getId())).isEmpty();
            // 预检之后真的导入，不会被刚才那次判成“已有配方”
            assertThat(imports.importBoms(new com.cosmetic.scm.master.MasterImportService.BomImportReq(rows, false)).applied()).isTrue();
            plm.approveFirst();
            assertThat(master.bomLines(fg.getId())).hasSize(1);
        });
    }

    @Test
    void completingTwiceCreatesOneBatch() throws Exception {
        var mo = newOrder();
        as("prod1", () -> production.issue(mo.id()));
        var ext = production.detail(mo.id()).requirements().stream().filter(r -> r.supplyMode() == SupplyMode.OEM)
                .map(r -> new ProductionService.ExtMaterialReq(r.itemId(), "EXT", r.requiredQty())).toList();
        Long wh = mainWarehouse();
        long before = batches.count();
        int ok = race("prod1", i -> production.complete(mo.id(), new ProductionService.CompleteReq(BigDecimal.TEN, BusinessTime.today(), null, wh, true, null, ext)));
        assertThat(ok).isEqualTo(1);
        assertThat(batches.count()).isEqualTo(before + 1);
    }

    @Test
    void cancellingTwiceReturnsMaterialsOnce() throws Exception {
        var mo = newOrder();
        as("prod1", () -> production.issue(mo.id()));
        BigDecimal mid = mainOnHand("PK-BTL-001");
        int ok = race("prod1", i -> production.cancel(mo.id(), new ProductionService.CancelReq("重复点击")));
        assertThat(ok).isEqualTo(1);
        assertThat(mainOnHand("PK-BTL-001")).isEqualByComparingTo(mid.add(BigDecimal.TEN));
    }

    @Test
    void issueAndCancelTogetherLeaveConsistentStock() throws Exception {
        var mo = newOrder();
        BigDecimal before = mainOnHand("PK-BTL-001");
        race("prod1", i -> i % 2 == 0 ? production.issue(mo.id()) : production.cancel(mo.id(), new ProductionService.CancelReq("同时")));
        MoStatus status = orders.findById(mo.id()).orElseThrow().getStatus();
        BigDecimal expected = status == MoStatus.ISSUED ? before.subtract(BigDecimal.TEN) : before;
        assertThat(mainOnHand("PK-BTL-001")).isEqualByComparingTo(expected);
    }

    /** 两张单同时抢受托厂手里的同一批余料：余料只能记到一张单上，不够的从自有仓发。 */
    @Test
    void leftoverAtTheFactoryIsUsedOnlyOnceAndSignedAndCountedOnce() throws Exception {
        long[] id = new long[4];
        as("admin", () -> {
            Long f = master.createPartner(new com.cosmetic.scm.master.MasterDtos.PartnerReq("OEM-LEFT", "余料受托厂", PartnerKind.OEM, "LIC-LEFT", BusinessTime.today().plusYears(2), "护肤类", "LFT", null, 0, null, null, true, false)).id();
            supplierSteps.qualify(f);
            Long w = master.createWarehouse(new com.cosmetic.scm.master.MasterDtos.WarehouseReq("WH-LEFT", "余料寄存仓", com.cosmetic.scm.domain.WarehouseKind.OEM, f)).id();
            Item rm = master.createItem(new com.cosmetic.scm.master.MasterDtos.ItemReq("RM-LEFT", "余料原料", com.cosmetic.scm.domain.ItemType.RM, "kg", null, null, false, 24, null, null, true, new BigDecimal("1"), null));
            Item fg = master.createItem(new com.cosmetic.scm.master.MasterDtos.ItemReq("FG-LEFT", "余料成品", com.cosmetic.scm.domain.ItemType.FG, "瓶", null, null, false, 36, "备案-LEFT", new BigDecimal("30"), true, new BigDecimal("2"), null));
            imports.importBoms(new com.cosmetic.scm.master.MasterImportService.BomImportReq(List.of(new com.cosmetic.scm.master.MasterImportService.BomImportRow("FG-LEFT", "RM-LEFT", new BigDecimal("0.1"), SupplyMode.BRAND)), false));
            plm.approveFirst();
            id[0] = f;
            id[1] = w;
            id[2] = rm.getId();
            id[3] = fg.getId();
        });
        addStock("RM-LEFT", "LOT-LEFT", 100, com.cosmetic.scm.domain.BatchStatus.RELEASED);
        Long batch = batches.findByBatchNo("LOT-LEFT").orElseThrow().getId();
        Long main = master.listWarehouses().stream().filter(w -> "WH-MAIN".equals(w.code())).findFirst().orElseThrow().id();
        java.util.function.LongFunction<BigDecimal> at = w -> stocks.findByBatchId(batch).stream().filter(s -> s.getWarehouseId() == w).map(com.cosmetic.scm.inventory.Stock::getQty)
                .findFirst().orElse(BigDecimal.ZERO);
        long[] mos = new long[THREADS + 1];
        as("prod1", () -> {
            for (int i = 0; i <= THREADS; i++) {
                mos[i] = production.create(new ProductionService.CreateMoReq(id[0], id[3], new BigDecimal("100"), null)).id();
            }
            production.issue(mos[THREADS]);
            production.supplement(mos[THREADS], new ProductionService.SupplementReq(id[2], new BigDecimal("15"), "多备"));
            production.returnMaterial(mos[THREADS], new ProductionService.ReturnMaterialReq(batch, main, new BigDecimal("15"), "留厂", true));
        });
        // 余料 15、自有仓 75，每张要 10：最多 9 张，8 张都能发，余料先用完
        assertThat(race("prod1", i -> production.issue(mos[i]))).isEqualTo(THREADS);
        assertThat(at.apply(id[1])).isEqualByComparingTo("90");
        assertThat(at.apply(main)).isEqualByComparingTo("10");
        assertThat(issues.heldInConsignment(batch, id[1]).stream().map(com.cosmetic.scm.production.MfgIssueRepository.Held::getQty).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("90");

        var row = issues.findByMoIdOrderByIdAsc(mos[THREADS]).get(0);
        assertThat(race("prod1", i -> {
            oemReceipts.signOffline(mos[THREADS], new com.cosmetic.scm.production.OemReceiptService.OfflineReq(BusinessTime.today(), "王师傅",
                    List.of(new com.cosmetic.scm.production.OemReceiptService.LineReq(row.getId(), BigDecimal.TEN, false, null))));
            return i;
        })).isEqualTo(1);
        // 有差异的对账同时提交，只留一张待处理
        race("prod1", i -> {
            oemCounts.submitOffline(new com.cosmetic.scm.production.OemCountService.CountReq(id[1], BusinessTime.today(), "李工", null,
                    List.of(new com.cosmetic.scm.production.OemCountService.LineReq(batch, new BigDecimal("89"), null))));
            return i;
        });
        assertThat(oemCounts.pending().stream().filter(c -> c.factoryId() == id[0])).hasSize(1);
    }

    @Test
    void receivingTwiceCannotExceedOrderQty() throws Exception {
        Partner sup = partners.findAll().stream().filter(p -> p.getKind() == PartnerKind.SUPPLIER && p.isQualified()).findFirst().orElseThrow();
        Long rm = item("RM-GLY-002").getId();
        var po = new PurchaseService.PoView[1];
        as("purchase1", () -> po[0] = purchases.create(new PurchaseService.CreatePoReq(sup.getId(), List.of(new PurchaseService.PoLineReq(rm, BigDecimal.TEN)))));
        Long line = po[0].lines().get(0).id();
        Long wh = mainWarehouse();
        long before = batches.count();
        int ok = race("purchase1", i -> purchases.receive(po[0].id(), new PurchaseService.ReceiveReq(List.of(
                new PurchaseService.ReceiveLineReq(line, BigDecimal.TEN, "RACE-" + i, BusinessTime.today().minusDays(1), null, wh)))));
        assertThat(ok).isEqualTo(1);
        assertThat(batches.count()).isEqualTo(before + 1);
        assertThat(purchases.get(po[0].id()).lines().get(0).receivedQty()).isEqualByComparingTo("10");
    }

    @Test
    void aBatchHasOnlyOneEffectiveReceiptCheck() throws Exception {
        Partner sup = partners.findAll().stream().filter(p -> p.getKind() == PartnerKind.SUPPLIER && p.isQualified()).findFirst().orElseThrow();
        var made = new String[1];
        as("purchase1", () -> {
            var po = purchases.create(new PurchaseService.CreatePoReq(sup.getId(), List.of(new PurchaseService.PoLineReq(item("PK-BTL-001").getId(), BigDecimal.TEN))));
            made[0] = purchases.receive(po.id(), new PurchaseService.ReceiveReq(List.of(new PurchaseService.ReceiveLineReq(po.lines().get(0).id(), BigDecimal.TEN,
                    "RCK-RACE", null, null, mainWarehouse())))).get(0);
        });
        Long batch = batches.findByBatchNo(made[0]).orElseThrow().getId();
        var results = new java.util.EnumMap<com.cosmetic.scm.domain.ReceiptCheckItem, com.cosmetic.scm.domain.CheckResult>(com.cosmetic.scm.domain.ReceiptCheckItem.class);
        com.cosmetic.scm.domain.rules.ReceiptCheckRule.items(com.cosmetic.scm.domain.ItemType.PK).forEach(i -> results.put(i, com.cosmetic.scm.domain.CheckResult.OK));
        // 后到的看到已有记录，没写更正原因就不能覆盖
        int ok = race("qa1", i -> receiptChecks.register(batch, new com.cosmetic.scm.purchase.ReceiptCheckService.RegisterReq("SH-" + i, results, null, null)));
        assertThat(ok).isEqualTo(1);
        assertThat(receiptChecks.detail(batch).history()).isEmpty();
    }

    @Test
    void keyMaterialIsSignedOnceAndABatchIsSampledAndUsedOnlyOnce() throws Exception {
        var pending = keyMaterials.overview().rows().stream().filter(r -> r.status() == com.cosmetic.scm.domain.KeyMaterialStatus.PENDING).findFirst().orElseThrow();
        var approve = new com.cosmetic.scm.keymaterial.KeyMaterialService.ApproveReq(
                List.of(new com.cosmetic.scm.keymaterial.KeyMaterialService.EntryRef(pending.itemId(), pending.id())), "Demo@12345");
        assertThat(race("qso1", i -> keyMaterials.approve(approve))).isEqualTo(1);

        Partner sup = partners.findAll().stream().filter(p -> p.getKind() == PartnerKind.SUPPLIER && p.isQualified()).findFirst().orElseThrow();
        var made = new String[1];
        as("purchase1", () -> {
            var po = purchases.create(new PurchaseService.CreatePoReq(sup.getId(), List.of(new PurchaseService.PoLineReq(pending.itemId(), BigDecimal.TEN))));
            made[0] = purchases.receive(po.id(), new PurchaseService.ReceiveReq(List.of(new PurchaseService.ReceiveLineReq(po.lines().get(0).id(), BigDecimal.TEN,
                    "KS-RACE", BusinessTime.today().minusDays(1), null, mainWarehouse())))).get(0);
        });
        Long batch = batches.findByBatchNo(made[0]).orElseThrow().getId();
        Long wh = mainWarehouse();
        assertThat(race("qa1", i -> rawSamples.take(batch, new com.cosmetic.scm.keymaterial.RawSampleService.TakeReq(
                BigDecimal.ONE, wh, "柜 " + i, "甲厂", null, true)))).isEqualTo(1);
        assertThat(inventory.onHand(batch)).isEqualByComparingTo("9");

        Long sample = rawSamples.check(batch).sample().id();
        assertThat(race("qa1", i -> rawSamples.use(batch, sample, new com.cosmetic.scm.keymaterial.RawSampleService.UseReq(BigDecimal.ONE, "同时领用")))).isEqualTo(1);
        assertThat(rawSamples.check(batch).sample().remainingQty()).isZero();
    }

    @Test
    void retainSampleCannotBeOverdrawn() throws Exception {
        var sample = samples.findAll().get(0);
        int qty = sample.getRemainingQty();
        int ok = race("qa1", i -> retains.use(sample.getId(), new RetainService.UseReq(qty, "同时领用")));
        assertThat(ok).isEqualTo(1);
        assertThat(samples.findById(sample.getId()).orElseThrow().getRemainingQty()).isZero();
    }

    @Test
    void concurrentSalesNeverOversellAndAllAvailableStockCanSell() throws Exception {
        Long wh = mainWarehouse();
        Partner customer = partners.findAll().stream().filter(p -> "CUS-HD".equals(p.getCode())).findFirst().orElseThrow();
        Long fg = item("FG-SER-001").getId();
        // 这个客户能分配到的量（已放行、满足效期门槛），不含待放行的批次
        BigDecimal sellable = inventory.allocate(fg, new BigDecimal("99999999"), List.of(wh), customer.getMinShelfPct() / 100.0).picks().stream()
                .map(p -> p.qty()).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal available = stocks.findAll().stream().filter(s -> s.getItemId().equals(fg) && s.getWarehouseId().equals(wh))
                .map(s -> s.getQty()).reduce(BigDecimal.ZERO, BigDecimal::add);
        // 每单量跨越多个批次：后到的必须按前一单扣完后的最新库存分配，不能因为读到旧数据误报库存不足
        BigDecimal each = sellable.divide(BigDecimal.valueOf(THREADS + 1), 0, java.math.RoundingMode.DOWN);
        int ok = race("sales1", i -> sales.create(new SalesService.SoReq(customer.getId(), wh, List.of(new SalesService.SoLineReq(fg, each)))));
        assertThat(ok).isEqualTo(THREADS);
        assertThat(stocks.findAll()).allMatch(s -> s.getQty().signum() >= 0);
        BigDecimal after = stocks.findAll().stream().filter(s -> s.getItemId().equals(fg) && s.getWarehouseId().equals(wh))
                .map(s -> s.getQty()).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(after).isEqualByComparingTo(available.subtract(each.multiply(BigDecimal.valueOf(THREADS))));
    }

    @Autowired com.cosmetic.scm.inventory.StockTxnRepository txns;

    /** 每个用例之后都对账：任何一个批次、仓库的库存余额都必须等于流水合计。第一个用例之后同时覆盖示例数据的所有流程。 */
    @org.junit.jupiter.api.AfterEach
    void stockAlwaysEqualsItsLedger() {
        java.util.Map<String, BigDecimal> ledger = new java.util.HashMap<>();
        txns.findAll().forEach(t -> ledger.merge(t.getBatchId() + "/" + t.getWarehouseId(), t.getQtyDelta(), BigDecimal::add));
        stocks.findAll().forEach(s -> {
            BigDecimal posted = ledger.remove(s.getBatchId() + "/" + s.getWarehouseId());
            assertThat(posted == null ? BigDecimal.ZERO : posted).as("批次 %d 仓库 %d 的流水合计", s.getBatchId(), s.getWarehouseId())
                    .isEqualByComparingTo(s.getQty());
        });
        // 有流水却没有库存行：合计必须是 0
        ledger.forEach((k, v) -> assertThat(v).as("没有库存行的 %s", k).isEqualByComparingTo(BigDecimal.ZERO));
    }

    // ---------- 下面的用例各用一个新建的成品，互相不影响 ----------

    private final java.util.concurrent.atomic.AtomicInteger seq = new java.util.concurrent.atomic.AtomicInteger();

    private com.cosmetic.scm.security.AppUser user(String name) {
        return users.findByUsername(name).orElseThrow();
    }

    private Partner customer() {
        return partners.findAll().stream().filter(p -> "CUS-HD".equals(p.getCode())).findFirst().orElseThrow();
    }

    private Long returnWarehouse() {
        return master.listWarehouses().stream().filter(w -> w.kind() == com.cosmetic.scm.domain.WarehouseKind.RETURN).findFirst().orElseThrow().id();
    }

    /** 新建一个成品（带备案编号），并期初导入一批指定状态的库存。 */
    private Item newProduct(String prefix, int qty, com.cosmetic.scm.domain.BatchStatus status) {
        String code = "FG-" + prefix + "-" + System.nanoTime() % 100000 + seq.incrementAndGet();
        as("admin", () -> master.createItem(new com.cosmetic.scm.master.MasterDtos.ItemReq(code, "并发" + prefix, com.cosmetic.scm.domain.ItemType.FG, "瓶", null, null,
                false, 36, "备案-" + code, new BigDecimal("30"), true, null, null)));
        addStock(code, code + "-B1", qty, status);
        return item(code);
    }

    private void addStock(String code, String batchNo, int qty, com.cosmetic.scm.domain.BatchStatus status) {
        as("qso1", () -> {
            var row = new com.cosmetic.scm.inventory.OpeningStockService.OpeningRow(code, batchNo, null, BusinessTime.today().minusDays(30), null, "WH-MAIN",
                    BigDecimal.valueOf(qty), status, null, "RPT-" + batchNo, status == com.cosmetic.scm.domain.BatchStatus.RELEASED ? 2 : null, status == com.cosmetic.scm.domain.BatchStatus.RELEASED ? "留样柜" : null);
            var res = opening.run(new com.cosmetic.scm.inventory.OpeningStockService.OpeningReq(List.of(row), false, null), user("qso1"));
            assertThat(res.errors()).isEmpty();
        });
    }

    private Item newReleased(String prefix, int qty) {
        return newProduct(prefix, qty, com.cosmetic.scm.domain.BatchStatus.RELEASED);
    }

    private com.cosmetic.scm.inventory.Batch batchOf(Item fg) {
        return batches.findAll().stream().filter(b -> b.getItemId().equals(fg.getId())).findFirst().orElseThrow();
    }

    /** 这个物料在指定仓的库存合计。 */
    private BigDecimal qtyIn(Item it, Long wh) {
        return stocks.findAll().stream().filter(s -> s.getItemId().equals(it.getId()) && s.getWarehouseId().equals(wh))
                .map(s -> s.getQty()).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private void sell(Item fg, int qty) {
        as("sales1", () -> sales.create(new SalesService.SoReq(customer().getId(), mainWarehouse2(), List.of(new SalesService.SoLineReq(fg.getId(), BigDecimal.valueOf(qty))))));
    }

    private Long mainWarehouse2() {
        return master.listWarehouses().stream().filter(w -> "WH-MAIN".equals(w.code())).findFirst().orElseThrow().id();
    }

    @Test
    void openingImportRunsOnce() throws Exception {
        String code = "FG-OPEN-" + System.nanoTime() % 100000;
        as("admin", () -> master.createItem(new com.cosmetic.scm.master.MasterDtos.ItemReq(code, "并发期初", com.cosmetic.scm.domain.ItemType.FG, "瓶", null, null,
                false, 36, "备案-" + code, new BigDecimal("30"), true, null, null)));
        var row = new com.cosmetic.scm.inventory.OpeningStockService.OpeningRow(code, code + "-B1", null, BusinessTime.today().minusDays(30), null, "WH-MAIN",
                new BigDecimal("50"), com.cosmetic.scm.domain.BatchStatus.RELEASED, null, "RPT", 2, "留样柜");
        race("qso1", i -> {
            var res = opening.run(new com.cosmetic.scm.inventory.OpeningStockService.OpeningReq(List.of(row), false, null), user("qso1"));
            if (!res.errors().isEmpty()) {
                throw new com.cosmetic.scm.common.BizException(res.errors().get(0).message());
            }
            return res;
        });
        assertThat(qtyIn(item(code), mainWarehouse2())).isEqualByComparingTo("50");
    }

    @Test
    void dealerOrderApprovedTwiceShipsOnce() throws Exception {
        Item fg = newReleased("DLR", 100);
        var order = new com.cosmetic.scm.dealer.DealerService.OrderView[1];
        as("dealer1", () -> order[0] = dealers.submit(new com.cosmetic.scm.dealer.DealerService.OrderReq(null, null,
                List.of(new com.cosmetic.scm.dealer.DealerService.LineReq(fg.getId(), new BigDecimal("5"))))));
        Long wh = mainWarehouse2();
        int ok = race("sales1", i -> dealers.approve(order[0].id(), new com.cosmetic.scm.dealer.DealerService.ApproveReq(wh)));
        assertThat(ok).isEqualTo(1);
        assertThat(qtyIn(fg, wh)).isEqualByComparingTo("95");
    }

    @Test
    void dealerOrderApproveAndRejectTogetherLeaveOneOutcome() throws Exception {
        Item fg = newReleased("DLX", 100);
        var order = new com.cosmetic.scm.dealer.DealerService.OrderView[1];
        as("dealer1", () -> order[0] = dealers.submit(new com.cosmetic.scm.dealer.DealerService.OrderReq(null, null,
                List.of(new com.cosmetic.scm.dealer.DealerService.LineReq(fg.getId(), new BigDecimal("5"))))));
        Long wh = mainWarehouse2();
        int ok = race("sales1", i -> i % 2 == 0 ? dealers.approve(order[0].id(), new com.cosmetic.scm.dealer.DealerService.ApproveReq(wh))
                : dealers.reject(order[0].id(), new com.cosmetic.scm.dealer.DealerService.RejectReq("同时驳回")));
        assertThat(ok).isEqualTo(1);
        var status = dealerOrders.findById(order[0].id()).orElseThrow().getStatus();
        assertThat(qtyIn(fg, wh)).isEqualByComparingTo(status == com.cosmetic.scm.domain.DealerOrderStatus.APPROVED ? "95" : "100");
    }

    @Test
    void returnsCannotExceedWhatWasShipped() throws Exception {
        Item fg = newReleased("RTN", 100);
        sell(fg, 10);
        Long batch = batchOf(fg).getId();
        Long rt = returnWarehouse();
        Long cus = customer().getId();
        int ok = race("sales1", i -> returnService.create(new com.cosmetic.scm.salesreturn.ReturnService.ReturnReq(cus, rt, null, "同时退货",
                List.of(new com.cosmetic.scm.salesreturn.ReturnService.ReturnLineReq(batch, BigDecimal.TEN)))));
        assertThat(ok).isEqualTo(1);
        assertThat(qtyIn(fg, rt)).isEqualByComparingTo("10");
    }

    @Test
    void returnLineDisposedTwiceMovesStockOnce() throws Exception {
        Item fg = newReleased("DSP", 100);
        sell(fg, 10);
        Long rt = returnWarehouse();
        Long wh = mainWarehouse2();
        var view = new com.cosmetic.scm.salesreturn.ReturnService.ReturnView[1];
        as("sales1", () -> view[0] = returnService.create(new com.cosmetic.scm.salesreturn.ReturnService.ReturnReq(customer().getId(), rt, null, "退回",
                List.of(new com.cosmetic.scm.salesreturn.ReturnService.ReturnLineReq(batchOf(fg).getId(), BigDecimal.TEN)))));
        Long line = view[0].lines().get(0).id();
        int ok = race("qa1", i -> returnService.dispose(line, new com.cosmetic.scm.salesreturn.ReturnService.DisposeReq(
                com.cosmetic.scm.domain.ReturnDisposition.RESTOCK, wh, "完好转可售", null), user("qa1")));
        assertThat(ok).isEqualTo(1);
        assertThat(qtyIn(fg, rt)).isZero();
        assertThat(qtyIn(fg, wh)).isEqualByComparingTo("100");
    }

    @Test
    void sameBatchCanOnlyHaveOneOpenRecall() throws Exception {
        Item fg = newReleased("RCL", 100);
        sell(fg, 10);
        String batchNo = batchOf(fg).getBatchNo();
        Long batchId = batchOf(fg).getId();
        int ok = race("qso1", i -> recalls.create(new com.cosmetic.scm.recall.RecallService.RecallReq(batchNo, null, "同时发起", null), user("qso1")));
        assertThat(ok).isEqualTo(1);
        assertThat(recallRepo.findByBatchIdIn(List.of(batchId))).hasSize(1);
    }

    @Test
    void recallNoticeAndCloseTakeEffectOnce() throws Exception {
        Item fg = newReleased("RCN", 100);
        sell(fg, 10);
        var view = new com.cosmetic.scm.recall.RecallService.RecallView[1];
        as("qso1", () -> view[0] = recalls.create(new com.cosmetic.scm.recall.RecallService.RecallReq(batchOf(fg).getBatchNo(), null, "通知", null), user("qso1")));
        Long notice = view[0].notices().get(0).id();
        assertThat(race("qa1", i -> recalls.notify(notice, new com.cosmetic.scm.recall.RecallService.NotifyReq("已电话通知")))).isEqualTo(1);
        as("qso1", () -> recalls.addReport(view[0].id(), new com.cosmetic.scm.recall.RecallService.ReportReq(com.cosmetic.scm.domain.RecallReportKind.PLAN,
                LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")), "某省药品监督管理局", null, null)));
        assertThat(race("qso1", i -> recalls.close(view[0].id(), new com.cosmetic.scm.recall.RecallService.CloseReq("回收完成", null), user("qso1")))).isEqualTo(1);
    }

    @Test
    void serialCodesCannotExceedBatchQty() throws Exception {
        Item fg = newReleased("SER", 30);
        var b = batchOf(fg);
        int ok = race("qa1", i -> serials.generate(new com.cosmetic.scm.serial.SerialService.GenerateReq(b.getBatchNo(), 30)));
        assertThat(ok).isEqualTo(1);
        assertThat(serialCodes.countByBatchId(b.getId())).isEqualTo(30);
    }

    private com.cosmetic.scm.integration.IntegrationService.PushReq push(String orderNo, Item fg, int qty) {
        return new com.cosmetic.scm.integration.IntegrationService.PushReq("RACE", "CUS-HD", "WH-MAIN", List.of(
                new com.cosmetic.scm.integration.IntegrationService.PushOrder(orderNo, null,
                        List.of(new com.cosmetic.scm.integration.IntegrationService.PushLine(fg.getCode(), BigDecimal.valueOf(qty))))));
    }

    @Test
    void samePlatformOrderPushedTogetherShipsOnce() throws Exception {
        Item fg = newReleased("PSH", 100);
        race("system", i -> integration.receive(push("PUSH-" + fg.getCode(), fg, 5)));
        assertThat(qtyIn(fg, mainWarehouse2())).isEqualByComparingTo("95");
    }

    @Test
    void retryingFailedChannelOrderTwiceShipsOnce() throws Exception {
        Item fg = newReleased("RTY", 10);
        String no = "RETRY-" + fg.getCode();
        var res = integration.receive(push(no, fg, 20));
        assertThat(res.get(0).status()).isEqualTo(com.cosmetic.scm.domain.ChannelOrderStatus.FAILED);
        addStock(fg.getCode(), fg.getCode() + "-B2", 20, com.cosmetic.scm.domain.BatchStatus.RELEASED);
        Long id = channelOrders.findByPlatformAndPlatformOrderNo("RACE", no).orElseThrow().getId();
        race("sales1", i -> integration.retry(id));
        assertThat(channelOrders.findById(id).orElseThrow().getStatus()).isEqualTo(com.cosmetic.scm.domain.ChannelOrderStatus.SHIPPED);
        assertThat(qtyIn(fg, mainWarehouse2())).isEqualByComparingTo("10");
    }

    @Test
    void cancelledChannelOrderStaysCancelledEvenIfRetryIsFailingAtTheSameTime() throws Exception {
        // 重试失败后单独开事务写“失败”：不能盖掉同一时刻已成功的取消，否则之后还能重试出库
        for (int round = 0; round < 5; round++) {
            Item fg = newReleased("CNL", 1);
            String no = "CANCEL-" + fg.getCode();
            integration.receive(push(no, fg, 20));
            Long id = channelOrders.findByPlatformAndPlatformOrderNo("RACE", no).orElseThrow().getId();
            race("sales1", i -> i == 0 ? integration.cancelOrder(id, "同时取消") : integration.retry(id));
            assertThat(channelOrders.findById(id).orElseThrow().getStatus()).isEqualTo(com.cosmetic.scm.domain.ChannelOrderStatus.CANCELLED);
        }
    }

    @Test
    void formulaChangeOnlyHasOneDraftAndTakesEffectOnce() throws Exception {
        String code = "FG-FML-" + System.nanoTime() % 100000;
        Long rm = item("RM-GLY-002").getId();
        var fgId = new Long[1];
        as("admin", () -> {
            fgId[0] = master.createItem(new com.cosmetic.scm.master.MasterDtos.ItemReq(code, "并发配方", com.cosmetic.scm.domain.ItemType.FG, "瓶", null, null,
                    false, 36, "备案-旧", new BigDecimal("30"), true, null, null)).getId();
            imports.importBoms(new com.cosmetic.scm.master.MasterImportService.BomImportReq(List.of(
                    new com.cosmetic.scm.master.MasterImportService.BomImportRow(code, "RM-GLY-002", new BigDecimal("0.001"), SupplyMode.BRAND)), false));
            plm.approveFirst();
        });
        var draftReq = new com.cosmetic.scm.plm.FormulaService.DraftReq("调整用量", List.of(
                new com.cosmetic.scm.master.MasterDtos.BomLineReq(rm, new BigDecimal("0.002"), SupplyMode.BRAND)));
        long before = formulaVersions.findByFgItemIdOrderByVersionNoDesc(fgId[0]).size();
        assertThat(race("prod1", i -> formulas.createDraft(fgId[0], draftReq))).isEqualTo(1);
        var versions = formulaVersions.findByFgItemIdOrderByVersionNoDesc(fgId[0]);
        assertThat(versions).hasSize((int) before + 1);
        Long v = versions.get(0).getId();
        as("prod1", () -> formulas.submit(v));

        var filing = new com.cosmetic.scm.plm.FilingService.FilingView[1];
        as("qa1", () -> filing[0] = filings.create(new com.cosmetic.scm.plm.FilingService.FilingReq(fgId[0], com.cosmetic.scm.domain.FilingType.GENERAL,
                com.cosmetic.scm.domain.FilingApplyKind.CHANGE, v, null, FilingSteps.formulaChangeReq(), null)));
        plm.attach(com.cosmetic.scm.domain.OwnerType.PRODUCT_FILING, filing[0].id());
        // 同时审核、同时登记提交都只成一次
        assertThat(race("qso1", i -> filings.review(filing[0].id(), com.cosmetic.scm.plm.FilingReviews.allPass(
                com.cosmetic.scm.domain.FilingReviewSubject.FILING, null, com.cosmetic.scm.demo.DemoDataLoader.DEMO_PASSWORD)))).isEqualTo(1);
        assertThat(race("qa1", i -> filings.submit(filing[0].id(), new com.cosmetic.scm.plm.FilingService.SubmitReq(BusinessTime.today())))).isEqualTo(1);
        assertThat(race("qa1", i -> filings.complete(filing[0].id(), new com.cosmetic.scm.plm.FilingService.CompleteReq("备案-" + i, BusinessTime.today(), null)))).isEqualTo(1);

        assertThat(race("qso1", i -> formulas.approve(v, user("qso1")))).isEqualTo(1);
        assertThat(master.bomLines(fgId[0])).hasSize(1);
        assertThat(formulaVersions.findByFgItemIdOrderByVersionNoDesc(fgId[0]).stream()
                .filter(x -> x.getStatus() == com.cosmetic.scm.domain.FormulaStatus.EFFECTIVE)).hasSize(1);

        // 同时申请改生产企业只留一条在办；登记完成和注销同时来，不会出现注销了又冒出一条现行的
        Long factory = partners.findAll().stream().filter(p -> p.getKind() == com.cosmetic.scm.domain.PartnerKind.OEM).findFirst().orElseThrow().getId();
        var move = new com.cosmetic.scm.plm.FilingService.FilingReq(fgId[0], com.cosmetic.scm.domain.FilingType.GENERAL, com.cosmetic.scm.domain.FilingApplyKind.CHANGE, null, null,
                List.of(new com.cosmetic.scm.plm.FilingContents.ChangeReq(com.cosmetic.scm.domain.FilingChangeItem.FACTORY, "换厂")), List.of(factory));
        assertThat(race("qa1", i -> filings.create(move))).isEqualTo(1);
        Long moving = filings.listByItem(fgId[0]).get(0).id();
        plm.attach(com.cosmetic.scm.domain.OwnerType.PRODUCT_FILING, moving);
        as("qso1", () -> filings.review(moving, com.cosmetic.scm.plm.FilingReviews.allPass(com.cosmetic.scm.domain.FilingReviewSubject.FILING, null,
                com.cosmetic.scm.demo.DemoDataLoader.DEMO_PASSWORD)));
        as("qa1", () -> filings.submit(moving, new com.cosmetic.scm.plm.FilingService.SubmitReq(BusinessTime.today())));
        race("qso1", i -> i % 2 == 0 ? filings.complete(moving, new com.cosmetic.scm.plm.FilingService.CompleteReq("备案-换厂", BusinessTime.today(), null))
                : filings.cancel(fgId[0], new com.cosmetic.scm.plm.FilingService.CancelReq(com.cosmetic.scm.domain.FilingCancelKind.REFILE, BusinessTime.today(), "重新备案",
                        com.cosmetic.scm.demo.DemoDataLoader.DEMO_PASSWORD)));
        assertThat(filings.listByItem(fgId[0]).stream().map(com.cosmetic.scm.plm.FilingService.FilingView::status)
                .filter(x -> x == com.cosmetic.scm.domain.FilingStatus.FILED || x == com.cosmetic.scm.domain.FilingStatus.CANCELLED).distinct()).hasSize(1);
    }

    /** 注销的同时有人又点了“登记完成”：两边加锁顺序一致（先成品后备案），后者按业务规则拒绝，不能是数据库死锁回滚。 */
    @Test
    void cancellingAndCompletingAFilingDoNotDeadlock() throws Exception {
        var fgId = new Long[1];
        as("admin", () -> fgId[0] = master.createItem(new com.cosmetic.scm.master.MasterDtos.ItemReq("FG-LCK-" + System.nanoTime() % 100000, "并发注销",
                com.cosmetic.scm.domain.ItemType.FG, "瓶", null, null, false, 36, "备案-锁", new BigDecimal("30"), true, null, null)).getId());
        Long filed = filings.listByItem(fgId[0]).get(0).id();
        var rolledBack = new java.util.concurrent.ConcurrentLinkedQueue<String>();
        assertThat(race("qso1", i -> {
            try {
                if (i == 0) {
                    return filings.cancel(fgId[0], new com.cosmetic.scm.plm.FilingService.CancelReq(com.cosmetic.scm.domain.FilingCancelKind.REFILE,
                            BusinessTime.today(), "重新备案", com.cosmetic.scm.demo.DemoDataLoader.DEMO_PASSWORD));
                }
                Thread.sleep(15L * i);  // 错开一点，落在注销锁住成品、还在核对密码的时候
                return filings.complete(filed, new com.cosmetic.scm.plm.FilingService.CompleteReq("备案-又点", BusinessTime.today(), null));
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            } catch (org.springframework.dao.ConcurrencyFailureException e) {
                rolledBack.add((i == 0 ? "注销：" : "登记完成：") + e.getMessage());
                throw e;
            }
        })).isEqualTo(1);
        assertThat(rolledBack).isEmpty();
        assertThat(filings.listByItem(fgId[0])).singleElement()
                .satisfies(x -> assertThat(x.status()).isEqualTo(com.cosmetic.scm.domain.FilingStatus.CANCELLED));
    }

    /** 改“有条件合格能否下单”的同时登记审核：不管谁先谁后，登记的单位最后都按新规则列入名录。 */
    @Test
    void conditionalAuditsRegisteredWhileTheRuleChangesFollowTheNewRule() throws Exception {
        List<Long> ids = new ArrayList<>();
        as("admin", () -> {
            for (int i = 0; i < THREADS; i++) {
                Partner p = new Partner();
                p.setCode("SUP-RULE-" + i);
                p.setName("并发审核" + i);
                p.setKind(PartnerKind.SUPPLIER);
                ids.add(partners.save(p).getId());
            }
        });
        assertThat(race("qso1", i -> {
            if (i == 0) {
                return purchaseRules.setConditional(new com.cosmetic.scm.purchase.PurchaseRuleService.ConditionalReq(true, "并发测试",
                        com.cosmetic.scm.demo.DemoDataLoader.DEMO_PASSWORD));
            }
            supplierSteps.audit(ids.get(i), BusinessTime.today().minusDays(1), com.cosmetic.scm.domain.AuditResult.CONDITIONAL);
            return true;
        })).isEqualTo(THREADS);
        assertThat(partners.findAllById(ids.subList(1, THREADS))).allMatch(Partner::isQualified);
    }

    /** 同时审批只成一次；同时提交变更只留一份待审批；改少数量和收货同时发生，收的不会超过改完的数量。 */
    @Test
    void purchaseOrderIsApprovedOnceAndChangesDoNotRaceReceipts() throws Exception {
        Long[] ids = new Long[2];
        as("admin", () -> {
            Partner p = new Partner();
            p.setCode("SUP-POA-" + System.nanoTime() % 100000);
            p.setName("并发审批");
            p.setKind(PartnerKind.SUPPLIER);
            ids[0] = partners.save(p).getId();
            supplierSteps.qualify(ids[0]);
            ids[1] = items.findAll().stream().filter(i -> i.getItemType() == com.cosmetic.scm.domain.ItemType.RM && i.isActive() && !i.isBanned())
                    .findFirst().orElseThrow().getId();
        });
        var rule = ruleRepo.current();
        rule.setApproveFrom(new BigDecimal("1000"));
        ruleRepo.save(rule);
        try {
            PurchaseService.PoView[] po = new PurchaseService.PoView[1];
            as("purchase1", () -> po[0] = purchases.create(new PurchaseService.CreatePoReq(ids[0],
                    List.of(new PurchaseService.PoLineReq(ids[1], new BigDecimal("20"), new BigDecimal("100"), BigDecimal.ZERO)))));
            var yes = new com.cosmetic.scm.purchase.PoPriceService.DecideReq(true, null, com.cosmetic.scm.demo.DemoDataLoader.DEMO_PASSWORD);
            assertThat(race("finance1", i -> poApprovals.decide(po[0].id(), yes))).isEqualTo(1);

            Long line = po[0].lines().get(0).id();
            assertThat(race("purchase1", i -> poChanges.change(po[0].id(), new com.cosmetic.scm.purchase.PoChangeService.ChangeReq(
                    List.of(new com.cosmetic.scm.purchase.PoChangeService.QtyReq(line, new BigDecimal(30 + i))), null, "加量")))).isEqualTo(1);
            Long change = poChangeRepo.findByPoIdAndStatus(po[0].id(), com.cosmetic.scm.domain.PoChangeStatus.PENDING).get(0).getId();
            assertThat(race("finance1", i -> poChanges.decide(change, yes))).isEqualTo(1);

            // 每次收 5，同时有人把数量改成 10：不管谁先谁后，已收的不会超过订购的
            Long wh = warehouses.findAll().stream().filter(w -> w.getKind() == com.cosmetic.scm.domain.WarehouseKind.OWN).findFirst().orElseThrow().getId();
            race("purchase1", i -> i == 0
                    ? poChanges.change(po[0].id(), new com.cosmetic.scm.purchase.PoChangeService.ChangeReq(
                            List.of(new com.cosmetic.scm.purchase.PoChangeService.QtyReq(line, BigDecimal.TEN)), null, "减量"))
                    : purchases.receive(po[0].id(), new PurchaseService.ReceiveReq(List.of(
                            new PurchaseService.ReceiveLineReq(line, new BigDecimal("5"), "RACE-" + i, null, null, wh)))));
            as("purchase1", () -> {
                var after = purchases.get(po[0].id()).lines().get(0);
                assertThat(after.receivedQty()).isLessThanOrEqualTo(after.qty());
            });
        } finally {
            rule = ruleRepo.current();
            rule.setApproveFrom(null);
            ruleRepo.save(rule);
        }
    }

    /** 同一供应商、物料和生产企业同时登记只成一条；换版后同时签批只成一次，名录里始终只有一条在用；同时移出只成一次。 */
    @Test
    void oneSourceHasOnlyOneListedEntryWhenPeopleActTogether() throws Exception {
        Long[] ids = new Long[2];
        as("admin", () -> {
            Partner p = new Partner();
            p.setCode("SUP-AML-" + System.nanoTime() % 100000);
            p.setName("并发名录");
            p.setKind(PartnerKind.SUPPLIER);
            ids[0] = partners.save(p).getId();
            ids[1] = item("RM-GLY-002").getId();
            supplierSteps.qualify(ids[0]);
        });
        String pwd = com.cosmetic.scm.demo.DemoDataLoader.DEMO_PASSWORD;
        var req = new com.cosmetic.scm.approvedlist.ApprovedMaterialService.RegisterReq(ids[1], "甲厂", null, "符合内控标准", "并发测试");
        for (int round = 0; round < 2; round++) {
            assertThat(race("purchase1", i -> approvedMaterials.register(ids[0], req))).isEqualTo(1);
            Long pending = approvedList(ids[0], com.cosmetic.scm.domain.ApprovedMaterialStatus.PENDING).get(0);
            assertThat(race("qso1", i -> approvedMaterials.approve(new com.cosmetic.scm.approvedlist.ApprovedMaterialService.ApproveReq(
                    List.of(new com.cosmetic.scm.approvedlist.ApprovedMaterialService.EntryRef(ids[0], pending)), pwd)))).isEqualTo(1);
            assertThat(approvedList(ids[0], com.cosmetic.scm.domain.ApprovedMaterialStatus.APPROVED)).containsExactly(pending);
        }
        Long current = approvedList(ids[0], com.cosmetic.scm.domain.ApprovedMaterialStatus.APPROVED).get(0);
        assertThat(race("qso1", i -> approvedMaterials.retire(ids[0], current,
                new com.cosmetic.scm.approvedlist.ApprovedMaterialService.RetireReq("并发测试", pwd)))).isEqualTo(1);
        assertThat(approvedList(ids[0], com.cosmetic.scm.domain.ApprovedMaterialStatus.RETIRED)).hasSize(2);
    }

    private List<Long> approvedList(Long supplierId, com.cosmetic.scm.domain.ApprovedMaterialStatus status) {
        return approvedEntries.findBySupplierIdInOrderById(List.of(supplierId)).stream().filter(a -> a.getStatus() == status)
                .map(com.cosmetic.scm.approvedlist.ApprovedMaterial::getId).toList();
    }

    /** 同时送审只成一份；同时审核只成一次，不一致的只生成一份偏差。 */
    @Test
    void consistencyReviewIsSubmittedAndConcludedOnce() throws Exception {
        // 用新成品：留下“不一致”的结论会拦住别的用例发料
        String code = "FG-YZ-" + System.nanoTime() % 100000;
        var fgId = new Long[1];
        as("admin", () -> {
            fgId[0] = master.createItem(new com.cosmetic.scm.master.MasterDtos.ItemReq(code, "并发一致性", com.cosmetic.scm.domain.ItemType.FG, "瓶", null, null,
                    false, 36, "备案" + code, new BigDecimal("30"), true, null, null)).getId();
            imports.importBoms(new com.cosmetic.scm.master.MasterImportService.BomImportReq(List.of(
                    new com.cosmetic.scm.master.MasterImportService.BomImportRow(code, "RM-GLY-002", new BigDecimal("0.001"), SupplyMode.BRAND)), false));
            plm.approveFirst();
        });
        Long fg = fgId[0];
        Long factory = partners.findAll().stream().filter(p -> "OEM-A3".equals(p.getCode())).findFirst().orElseThrow().getId();
        var req = new com.cosmetic.scm.plm.ConsistencyReviewService.CreateReq(fg, factory, "并发工艺规程", null);
        assertThat(race("prod1", i -> consistency.create(req))).isEqualTo(1);
        Long id = consistencyReviews.findByStatusOrderById(com.cosmetic.scm.domain.ConsistencyStatus.PENDING).stream()
                .filter(r -> r.getFgItemId().equals(fg) && r.getFactoryId().equals(factory)).findFirst().orElseThrow().getId();
        var bad = new com.cosmetic.scm.plm.ConsistencyReviewService.ReviewReq(java.util.Arrays.stream(com.cosmetic.scm.domain.ConsistencyItem.values())
                .map(x -> new com.cosmetic.scm.plm.ConsistencyReviewService.ItemReq(x, false, "对不上")).toList(), null, "暂停投产", com.cosmetic.scm.demo.DemoDataLoader.DEMO_PASSWORD);
        assertThat(race("qso1", i -> consistency.review(id, bad))).isEqualTo(1);
        assertThat(deviationRepo.findAll().stream().filter(d -> d.getDescription().contains("已采取的措施：暂停投产") && d.getTitle().startsWith(code))).hasSize(1);
    }

    /** 这个竞态窗口很小，单跑一轮几乎测不出来（CI 上才偶发），所以连续多轮。 */
    @Test
    void formulaDraftRaceRepeatedOnFreshProducts() throws Exception {
        Long rm = item("RM-GLY-002").getId();
        for (int round = 0; round < 40; round++) {
            String code = "FG-FRC-" + System.nanoTime() % 1000000 + "-" + round;
            var fgId = new Long[1];
            as("admin", () -> {
                fgId[0] = master.createItem(new com.cosmetic.scm.master.MasterDtos.ItemReq(code, "竞态配方", com.cosmetic.scm.domain.ItemType.FG, "瓶", null, null,
                        false, 36, null, new BigDecimal("30"), true, null, null)).getId();
                imports.importBoms(new com.cosmetic.scm.master.MasterImportService.BomImportReq(List.of(
                        new com.cosmetic.scm.master.MasterImportService.BomImportRow(code, "RM-GLY-002", new BigDecimal("0.001"), SupplyMode.BRAND)), false));
                plm.approveFirst();
            });
            var req = new com.cosmetic.scm.plm.FormulaService.DraftReq("调整用量", List.of(
                    new com.cosmetic.scm.master.MasterDtos.BomLineReq(rm, new BigDecimal("0.002"), SupplyMode.BRAND)));
            assertThat(race("prod1", i -> formulas.createDraft(fgId[0], req))).as("第 %d 轮", round).isEqualTo(1);
        }
    }

    @Test
    void capaAndDeviationStepsTakeEffectOnce() throws Exception {
        var dev = new com.cosmetic.scm.qms.DeviationService.DeviationView[1];
        var capa = new com.cosmetic.scm.qms.DeviationService.CapaView[1];
        as("qa1", () -> {
            dev[0] = deviations.create(new com.cosmetic.scm.qms.DeviationService.DeviationReq(BusinessTime.today(), com.cosmetic.scm.domain.DeviationArea.PRODUCTION,
                    com.cosmetic.scm.domain.DeviationLevel.MAJOR, null, "并发偏差", "描述", null, BusinessTime.today().plusDays(7)));
            deviations.investigate(dev[0].id(), new com.cosmetic.scm.qms.DeviationService.InvestigateReq("根本原因"));
            capa[0] = deviations.createCapa(new com.cosmetic.scm.qms.DeviationService.CapaReq(com.cosmetic.scm.domain.CapaSource.DEVIATION, null, dev[0].id(),
                    com.cosmetic.scm.domain.CapaType.CORRECTIVE, "措施", "负责人", BusinessTime.today().plusDays(7)));
        });
        assertThat(race("prod1", i -> deviations.finishCapa(capa[0].id(), new com.cosmetic.scm.qms.DeviationService.CapaDoneReq("已完成")))).isEqualTo(1);
        assertThat(race("qa1", i -> deviations.verifyCapa(capa[0].id(), new com.cosmetic.scm.qms.DeviationService.CapaVerifyReq(true, "有效", null), user("qa1")))).isEqualTo(1);
        assertThat(race("qa1", i -> deviations.close(dev[0].id(), new com.cosmetic.scm.qms.DeviationService.CloseReq("关闭", null), user("qa1")))).isEqualTo(1);
    }

    @Test
    void creditLimitHoldsWhenShipmentsRace() throws Exception {
        Item fg = newReleased("CREDIT", 50);
        Partner base = customer();
        Partner c = new Partner();
        c.setCode("CUS-CR-" + System.nanoTime() % 100000 + seq.incrementAndGet());
        c.setName("并发授信客户");
        c.setKind(PartnerKind.CUSTOMER);
        c.setChannel(base.getChannel());
        c.setCreditLimit(new BigDecimal("500"));
        partners.save(c);
        Long wh = mainWarehouse2();
        BigDecimal before = qtyIn(fg, wh);
        // 每张 100 元，额度只够 5 张：额度是算出来的，靠出库先锁客户行排队（MySQL 上第一版 6 张全过）
        int ok = race("sales1", List.of("ROLE_SALES"), i -> sales.create(new SalesService.SoReq(c.getId(), wh,
                List.of(new SalesService.SoLineReq(fg.getId(), BigDecimal.ONE, new BigDecimal("100"), null)))));
        assertThat(ok).isEqualTo(5);
        assertThat(qtyIn(fg, wh)).isEqualByComparingTo(before.subtract(BigDecimal.valueOf(5)));
    }

    @Test
    void marketReleaseTwiceTakesEffectOnce() throws Exception {
        Item fg = newProduct("REL", 50, com.cosmetic.scm.domain.BatchStatus.PENDING_RELEASE);
        Long batch = batchOf(fg).getId();
        long before = samples.count();
        int ok = race("qso1", i -> quality.marketRelease(batch, new com.cosmetic.scm.quality.QualityService.ReleaseReq(
                com.cosmetic.scm.domain.Decision.RELEASED, "RPT-" + i, "同时放行", true, true, true, true, 2, "留样柜", null), user("qso1")));
        assertThat(ok).isEqualTo(1);
        assertThat(samples.count()).isEqualTo(before + 1);
        assertThat(qtyIn(fg, mainWarehouse2())).isEqualByComparingTo("48");
    }

    @Autowired com.cosmetic.scm.production.OrderExceptionService orderExceptions;
    @Autowired com.cosmetic.scm.production.ProcessingFeeService fees;
    @Autowired com.cosmetic.scm.production.MfgIssueRepository mfgIssues;
    @Autowired com.cosmetic.scm.inventory.StockOpsService stockOps;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;

    private record Consignment(Long factory, Long warehouse, Long fg, com.cosmetic.scm.inventory.Batch lot) {
    }

    /** 有寄存仓的受托厂、一个只用一种品牌供料的成品（每瓶 1 kg），自有仓里 100 kg。 */
    private Consignment consignment(String key) {
        var made = new Long[3];
        as("admin", () -> {
            made[0] = supplierSteps.qualify(master.createPartner(new com.cosmetic.scm.master.MasterDtos.PartnerReq("OEM-C" + key, "并发受托厂" + key, PartnerKind.OEM,
                    "LIC-C" + key, BusinessTime.today().plusYears(2), "护肤类", null, null, 0, null, null, true, false)).id());
            made[1] = master.createWarehouse(new com.cosmetic.scm.master.MasterDtos.WarehouseReq("WH-C" + key, "并发寄存仓" + key, com.cosmetic.scm.domain.WarehouseKind.OEM, made[0])).id();
            master.createItem(new com.cosmetic.scm.master.MasterDtos.ItemReq("RM-C" + key, "并发供料" + key, com.cosmetic.scm.domain.ItemType.RM, "kg", null, null, false, 24, null, null, true, BigDecimal.TEN, null));
            made[2] = master.createItem(new com.cosmetic.scm.master.MasterDtos.ItemReq("FG-C" + key, "并发成品" + key, com.cosmetic.scm.domain.ItemType.FG, "瓶", null, null, false, 36, "备案C" + key,
                    new BigDecimal("30"), true, null, null)).getId();
            imports.importBoms(new com.cosmetic.scm.master.MasterImportService.BomImportReq(List.of(
                    new com.cosmetic.scm.master.MasterImportService.BomImportRow("FG-C" + key, "RM-C" + key, BigDecimal.ONE, SupplyMode.BRAND)), false));
            plm.approveFirst();
        });
        as("qso1", () -> assertThat(opening.run(new com.cosmetic.scm.inventory.OpeningStockService.OpeningReq(List.of(new com.cosmetic.scm.inventory.OpeningStockService.OpeningRow(
                "RM-C" + key, "LOT-C" + key, "S", BusinessTime.today().minusDays(9), BusinessTime.today().plusYears(1), "WH-MAIN", new BigDecimal("100"),
                com.cosmetic.scm.domain.BatchStatus.RELEASED, null, "COA", null, null)), false, null), user("qso1")).errors()).isEmpty());
        return new Consignment(made[0], made[1], made[2], batches.findByBatchNo("LOT-C" + key).orElseThrow());
    }

    private Long issuedOrder(Consignment c) {
        var id = new Long[1];
        as("prod1", () -> {
            id[0] = production.create(new ProductionService.CreateMoReq(c.factory(), c.fg(), BigDecimal.TEN, null)).id();
            production.issue(id[0]);
        });
        return id[0];
    }

    private BigDecimal inConsignment(Consignment c) {
        return stocks.findByBatchId(c.lot().getId()).stream().filter(s -> s.getWarehouseId().equals(c.warehouse())).map(s -> s.getQty()).findFirst().orElse(BigDecimal.ZERO);
    }

    private BigDecimal heldByOrders(Consignment c) {
        return mfgIssues.heldInConsignment(c.lot().getId(), c.warehouse()).stream().map(com.cosmetic.scm.production.MfgIssueRepository.Held::getQty).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static com.cosmetic.scm.production.OrderExceptionService.LossReq loss(Consignment c, String qty) {
        return new com.cosmetic.scm.production.OrderExceptionService.LossReq(c.lot().getId(), new BigDecimal(qty), "打翻", "已验过");
    }

    /** 寄存仓损耗：一张单剩多少只能报多少；和库存作业的报废同时做，也不会把别的单子的料报掉。 */
    @Test
    void consignmentLossesNeverTakeMoreThanTheOrderHas() throws Exception {
        Consignment c = consignment("LOSS");
        Long mo = issuedOrder(c);
        assertThat(race("qa1", i -> {
            orderExceptions.registerLoss(mo, loss(c, "3"), user("qa1"));
            return true;
        })).isEqualTo(3);
        assertThat(inConsignment(c)).isEqualByComparingTo("1");
        assertThat(heldByOrders(c)).isEqualByComparingTo("1");

        // 盘盈 10 kg 不属于任何单子，是余料：报废每次 4 kg，发料每张 1 kg 也先用它，谁先到谁用。
        // 不管先后，记在单子上的料不会被报废掉，剩下的余料也不够再报废一次
        as("prod1", () -> stockOps.adjust(new com.cosmetic.scm.inventory.StockOpsService.AdjustReq(c.warehouse(), "盘盈",
                List.of(new com.cosmetic.scm.inventory.StockOpsService.CountLineReq(c.lot().getId(), new BigDecimal("11"))))));
        List<Long> planned = new ArrayList<>();
        as("prod1", () -> {
            for (int i = 0; i < THREADS; i++) {
                planned.add(production.create(new ProductionService.CreateMoReq(c.factory(), c.fg(), BigDecimal.ONE, null)).id());
            }
        });
        race("qa1", i -> {
            if (i % 2 == 0) {
                return stockOps.scrap(new com.cosmetic.scm.inventory.StockOpsService.ScrapReq(c.warehouse(), "报废",
                        List.of(new com.cosmetic.scm.inventory.StockOpsService.QtyLineReq(c.lot().getId(), new BigDecimal("4"))), com.cosmetic.scm.demo.DemoDataLoader.DEMO_PASSWORD), user("qa1"));
            }
            return production.issue(planned.get(i));
        });
        assertThat(heldByOrders(c)).isEqualByComparingTo("5");
        assertThat(inConsignment(c).subtract(heldByOrders(c))).isBetween(BigDecimal.ZERO, new BigDecimal("3"));
    }

    /** 升级前已经少掉的 5 kg，两张单同时登记损耗时只抵一次。 */
    @Test
    void earlierDeductionIsOffsetOnlyOnce() throws Exception {
        Consignment c = consignment("OLD");
        List<Long> mos = List.of(issuedOrder(c), issuedOrder(c));
        as("qa1", () -> tx.executeWithoutResult(t -> inventory.change(inventory.batch(c.lot().getId()), c.warehouse(), new BigDecimal("-5"),
                com.cosmetic.scm.domain.TxnType.SCRAP, "SC-OLD")));
        assertThat(race("qa1", i -> {
            orderExceptions.registerLoss(mos.get(i % 2), loss(c, "2"), user("qa1"));
            return true;
        })).isEqualTo(THREADS);
        assertThat(heldByOrders(c)).isEqualByComparingTo("4");
        assertThat(inConsignment(c)).isEqualByComparingTo("4");
    }

    /** 完工和整批报废同时点，只有一个生效，料只核销一次。 */
    @Test
    void completingAndScrappingTogetherLeaveOneOutcome() throws Exception {
        Consignment c = consignment("END");
        Long mo = issuedOrder(c);
        Long other = issuedOrder(c);
        Long wh = mainWarehouse();
        assertThat(race("qa1", i -> {
            if (i % 2 == 0) {
                return production.complete(mo, new ProductionService.CompleteReq(BigDecimal.TEN, BusinessTime.today(), null, wh, true, null, List.of()));
            }
            orderExceptions.scrapOrder(mo, new com.cosmetic.scm.production.OrderExceptionService.ScrapOrderReq("乳化失败", "已验过"), user("qa1"));
            return true;
        })).isEqualTo(1);
        assertThat(inConsignment(c)).isEqualByComparingTo("10");
        assertThat(orders.findById(other).orElseThrow().getStatus()).isEqualTo(MoStatus.ISSUED);
        assertThat(deviationRepo.findByMoId(mo)).hasSize(orders.findById(mo).orElseThrow().getStatus() == MoStatus.SCRAPPED ? 1 : 0);
    }

    /** 抬加工费只成一份申请；同意和退回同时点只生效一个。 */
    @Test
    void processingFeeRaiseIsRequestedAndDecidedOnce() throws Exception {
        Consignment c = consignment("FEE");
        Long mo = issuedOrder(c);
        as("purchase1", () -> fees.setFee(mo, new com.cosmetic.scm.production.ProcessingFeeService.SetFeeReq(new BigDecimal("2"), null, null)));
        assertThat(race("purchase1", i -> fees.setFee(mo, new com.cosmetic.scm.production.ProcessingFeeService.SetFeeReq(new BigDecimal("3"), null, "涨价" + i)))).isEqualTo(1);
        Long change = fees.pending().stream().filter(x -> x.moId().equals(mo)).findFirst().orElseThrow().id();
        assertThat(race("finance1", i -> fees.decide(change, new com.cosmetic.scm.production.ProcessingFeeService.DecideReq(i % 2 == 0, "核对过报价单",
                com.cosmetic.scm.demo.DemoDataLoader.DEMO_PASSWORD)))).isEqualTo(1);
        assertThat(fees.pending()).noneMatch(x -> x.moId().equals(mo));
        assertThat(orders.findById(mo).orElseThrow().getProcessingUnitFee()).isIn(new BigDecimal("2.0000"), new BigDecimal("3.0000"));
    }

    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired com.cosmetic.scm.oemportal.OemPortalService oemPortal;
    @Autowired com.cosmetic.scm.recall.RecallStopAckRepository stopAckRepo;
    @Autowired com.cosmetic.scm.security.UserService accounts;
    @Autowired com.cosmetic.scm.oemcontract.OemContractService contracts;

    /** 受托厂在门户确认停产，同时质量部登记线下通知：一张委托单只留一条记录。 */
    @Test
    void stopNoticeIsConfirmedOnlyOnceOnlineOrOffline() throws Exception {
        Consignment c = consignment("STP");
        Long mo = issuedOrder(c);
        String batchNo = "FG-CSTP-B1";
        addStock("FG-CSTP", batchNo, 20, com.cosmetic.scm.domain.BatchStatus.RELEASED);
        as("admin", () -> accounts.newUser("oem-cstp", "并发受托厂账号", com.cosmetic.scm.demo.DemoDataLoader.DEMO_PASSWORD,
                java.util.EnumSet.of(com.cosmetic.scm.domain.Role.OEM_PORTAL), c.factory(), false));
        var recall = new Long[1];
        as("qso1", () -> recall[0] = recalls.create(new com.cosmetic.scm.recall.RecallService.RecallReq(batchNo, null, "停产通知", null, true, true), user("qso1")).id());
        var offline = new com.cosmetic.scm.recall.RecallService.StopNoticeReq(com.cosmetic.scm.domain.StopNoticeMethod.PHONE, "王厂长", BusinessTime.now(), null);
        assertThat(race("qa1", i -> {
            if (i % 2 == 0) {
                return recalls.registerStopNotice(recall[0], mo, offline);
            }
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("oem-cstp", null, List.of()));
            return oemPortal.ackRecallStop(mo, recall[0], new com.cosmetic.scm.oemportal.OemPortalService.StopAckReq(null));
        })).isEqualTo(1);
        assertThat(stopAckRepo.findAll()).filteredOn(a -> a.getMoId().equals(mo)).hasSize(1);
    }

    /** 同一项约定同时补充确认只成一次；几个人各补一项，一项都不会被后写的盖掉。 */
    @Test
    void contractTermsConfirmedTogetherAreAllKept() throws Exception {
        Consignment c = consignment("CTR");
        List<String> all = new ArrayList<>(com.cosmetic.scm.oemcontract.OemContractService.CLAUSES.keySet());
        var id = new Long[1];
        LocalDate today = BusinessTime.today();
        as("purchase1", () -> {
            id[0] = contracts.create(new com.cosmetic.scm.oemcontract.OemContractService.SaveReq(c.factory(), "并发合同", null, today, today, today.plusYears(1),
                    com.cosmetic.scm.domain.ContractSupply.BRAND, com.cosmetic.scm.domain.ContractSupply.BRAND, List.of(c.fg()), null, com.cosmetic.scm.domain.RecordKeeper.BRAND)).id();
            contracts.submit(id[0]);
        });
        plm.attach(com.cosmetic.scm.domain.OwnerType.OEM_CONTRACT, id[0]);
        String password = com.cosmetic.scm.demo.DemoDataLoader.DEMO_PASSWORD;
        as("qso1", () -> contracts.approve(id[0], new com.cosmetic.scm.oemcontract.OemContractService.ApproveReq(all, password)));
        // 模拟 V91 以前签批的合同：清单里没有后加的三项
        List<String> added = List.of("STANDARDS", "INCOMING", "LOGISTICS");
        jdbc.update("update oem_contract set clauses = ? where id = ?", String.join(",", all.stream().filter(x -> !added.contains(x)).toList()), id[0]);
        assertThat(race("qso1", i -> contracts.supplement(id[0], new com.cosmetic.scm.oemcontract.OemContractService.SupplementReq(
                List.of(added.get(i % 3)), null, "补充协议 " + i, password)))).isEqualTo(3);
        assertThat(contracts.listAll().stream().filter(x -> x.id().equals(id[0])).findFirst().orElseThrow().missingClauses()).isEmpty();
    }

    @Autowired com.cosmetic.scm.production.OrderApprovalService orderApprovals;
    @Autowired com.cosmetic.scm.production.OrderChangeService orderChanges;
    @Autowired com.cosmetic.scm.production.FactoryReplyService factoryReplies;
    @Autowired com.cosmetic.scm.production.MoOutputRepository moOutputs;

    /** 委托单只能批一次；同时批准和取消只成一个；变更一次一版，不会有两个同号的版本。 */
    @Test
    void outsourcedOrderIsApprovedOnceAndEveryChangeGetsItsOwnRevision() throws Exception {
        Consignment c = consignment("APR");
        var id = new Long[2];
        // 直接设审批线，不影响这个库里别的用例
        jdbc.update("update purchase_rule set oem_approve_qty = 1");
        try {
            as("prod1", () -> {
                id[0] = production.create(new ProductionService.CreateMoReq(c.factory(), c.fg(), BigDecimal.TEN, null)).id();
                id[1] = production.create(new ProductionService.CreateMoReq(c.factory(), c.fg(), BigDecimal.TEN, null)).id();
            });
        } finally {
            jdbc.update("update purchase_rule set oem_approve_qty = null");
        }
        var yes = new com.cosmetic.scm.production.OrderApprovalService.DecideReq(true, null, "Admin@123456");
        assertThat(race("admin", i -> orderApprovals.decide(id[0], yes))).isEqualTo(1);
        // 批准后还能取消，所以取消先成时批准必须失败，不会把取消的单子批成有效的
        race("admin", i -> i % 2 == 0 ? orderApprovals.decide(id[1], yes) : production.cancel(id[1], new ProductionService.CancelReq("同时")));
        assertThat(orders.findById(id[1]).orElseThrow().getStatus()).isEqualTo(MoStatus.CANCELLED);

        int ok = race("prod1", i -> orderChanges.change(id[0], new com.cosmetic.scm.production.OrderChangeService.ChangeReq(new BigDecimal(20 + i), BusinessTime.today(), "改数量" + i)));
        var history = orderChanges.history(id[0]);
        assertThat(ok).isEqualTo(THREADS);
        assertThat(history).extracting(com.cosmetic.scm.production.OrderChangeService.ChangeView::revisionNo).doesNotHaveDuplicates().hasSize(THREADS);
        assertThat(orders.findById(id[0]).orElseThrow().getRevisionNo()).isEqualTo(THREADS + 1);
        assertThat(orders.findById(id[0]).orElseThrow().getPlannedQty()).isEqualByComparingTo(history.get(0).newQty());

        // 同一版，门户确认和线下登记只留一条接单
        as("admin", () -> accounts.newUser("oem-capr", "并发接单账号", com.cosmetic.scm.demo.DemoDataLoader.DEMO_PASSWORD,
                java.util.EnumSet.of(com.cosmetic.scm.domain.Role.OEM_PORTAL), c.factory(), false));
        var confirmed = com.cosmetic.scm.domain.FactoryReply.CONFIRMED;
        assertThat(race("prod1", i -> {
            if (i % 2 == 0) {
                return factoryReplies.registerOffline(id[0], new com.cosmetic.scm.production.FactoryReplyService.OfflineReq(confirmed, "王厂长", "电话确认"));
            }
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("oem-capr", null, List.of()));
            return oemPortal.replyOrder(id[0], new com.cosmetic.scm.oemportal.OemPortalService.OrderReplyReq(confirmed, null, null, null));
        })).isEqualTo(1);
    }

    /** 同时登记几批完工：批次号次不重复，料不会核销两次；最后一批和提前结束只成一个。 */
    @Test
    void partialCompletionsNeverShareABatchNumberOrMaterial() throws Exception {
        Consignment c = consignment("PRT");
        Long mo = issuedOrder(c);
        Long wh = mainWarehouse();
        var use = List.of(new ProductionService.LeftoverReq(c.lot().getId(), new BigDecimal("2")));
        // 发了 10 kg，每批用 2 kg：最多 5 批
        int ok = race("prod1", i -> production.complete(mo, new ProductionService.CompleteReq(new BigDecimal("2"), BusinessTime.today(), "P-" + i, wh, true, null,
                List.of(), null, null, null, null, List.of(), true, use)));
        var outs = moOutputs.findByMoIdOrderBySeqNo(mo);
        assertThat(ok).isBetween(1, 5);
        assertThat(outs).extracting(com.cosmetic.scm.production.MoOutput::getSeqNo).containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, ok).boxed().toList());
        assertThat(inConsignment(c)).isEqualByComparingTo(new BigDecimal(10 - 2 * ok));
        assertThat(heldByOrders(c)).isEqualByComparingTo(inConsignment(c));
        assertThat(orders.findById(mo).orElseThrow().getActualQty()).isEqualByComparingTo(new BigDecimal(2 * ok));

        Long second = issuedOrder(c);
        as("prod1", () -> production.complete(second, new ProductionService.CompleteReq(new BigDecimal("2"), BusinessTime.today(), "Q-1", wh, true, null,
                List.of(), null, null, null, null, List.of(), true, use)));
        assertThat(race("prod1", i -> i % 2 == 0 ? production.finish(second, new ProductionService.FinishReq("不再生产"))
                : production.complete(second, new ProductionService.CompleteReq(new BigDecimal("8"), BusinessTime.today(), "Q-2", wh, true, null,
                        List.of(), null, null, null, null, List.of(), false, List.of())))).isEqualTo(1);
        assertThat(orders.findById(second).orElseThrow().getStatus()).isEqualTo(MoStatus.COMPLETED);
    }

    @Autowired com.cosmetic.scm.production.ReworkService reworks;
    @Autowired com.cosmetic.scm.supplierreturn.SupplierReturnService supplierReturns;
    @Autowired com.cosmetic.scm.settlement.SettlementService settlements;
    @Autowired com.cosmetic.scm.settlement.OemChargeService oemCharges;

    /** 同一批不合格成品：同时下返工单和退回，合计不超过库存；同时扣加工费，合计不超过结算过的；同时生成对账单，确认过的扣款只扣一次。 */
    @Test
    void rejectedProductIsNeverReworkedReturnedOrChargedTwice() throws Exception {
        Consignment c = consignment("NCR");
        Long mo = issuedOrder(c);
        Long wh = mainWarehouse();
        LocalDate today = BusinessTime.today();
        as("prod1", () -> production.complete(mo, new ProductionService.CompleteReq(BigDecimal.TEN, today, "N-1", wh, true, null, List.of(), null, null, null, null, List.of())));
        Long batch = moOutputs.findByMoIdOrderBySeqNo(mo).get(0).getBatchId();
        jdbc.update("update mfg_order set processing_unit_fee = 10, processing_tax_rate = 0 where id = ?", mo);
        jdbc.update("update batch set status = 'RELEASED' where id = ?", batch);
        var req = new com.cosmetic.scm.settlement.SettlementService.CreateReq(c.factory(), today, null, null, 30, true);
        assertThat(race("purchase1", i -> settlements.create(req))).isEqualTo(1);
        jdbc.update("update batch set status = 'REJECTED' where id = ?", batch);

        // 库存 10：每次返工或退回 4，只能成两次
        assertThat(race("prod1", i -> i % 2 == 0
                ? reworks.create(new com.cosmetic.scm.production.ReworkService.CreateReq(batch, new BigDecimal("4"), null, "漏液", "可返工", "换泵头", "RW-" + i))
                : supplierReturns.create(new com.cosmetic.scm.supplierreturn.SupplierReturnService.CreateReq(batch, wh, new BigDecimal("4"), "漏液", com.cosmetic.scm.domain.ReturnHandling.OTHER)))).isEqualTo(2);

        // 结算过 100：每笔扣 40，只能成两笔
        var fee = new com.cosmetic.scm.settlement.OemChargeService.CreateReq(c.factory(), mo, batch, com.cosmetic.scm.domain.ChargeKind.FEE, new BigDecimal("40"), null, "漏液");
        assertThat(race("purchase1", i -> oemCharges.create(fee))).isEqualTo(2);
        String password = com.cosmetic.scm.demo.DemoDataLoader.DEMO_PASSWORD;
        var mine = oemCharges.listAll().stream().filter(x -> x.factoryId().equals(c.factory())).map(com.cosmetic.scm.settlement.OemChargeService.ChargeView::id).toList();
        for (Long id : mine) {
            assertThat(race("purchase1", i -> oemCharges.offlineConfirm(id, new com.cosmetic.scm.settlement.OemChargeService.OfflineReq(today, "函", password)))).isEqualTo(1);
        }
        // 同时生成对账单和作废其中一笔扣款：对账单只有一张，作废了的不在单子里
        race("finance1", i -> i % 2 == 0 ? settlements.create(req)
                : oemCharges.cancel(mine.get(0), new com.cosmetic.scm.settlement.OemChargeService.CancelReq("不扣了", password)));
        var red = settlements.listAll().stream().filter(s -> s.supplierId().equals(c.factory()) && s.totalAmount().signum() < 0).toList();
        assertThat(red).hasSize(1);
        var after = oemCharges.listAll().stream().filter(x -> x.factoryId().equals(c.factory())).toList();
        assertThat(after.stream().filter(x -> x.status() == com.cosmetic.scm.domain.ChargeStatus.CANCELLED)).allMatch(x -> x.statementNo() == null);
        assertThat(red.get(0).totalAmount().negate()).isEqualByComparingTo(after.stream().filter(x -> x.statementNo() != null)
                .map(com.cosmetic.scm.settlement.OemChargeService.ChargeView::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
    }
}
