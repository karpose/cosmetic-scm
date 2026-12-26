package com.cosmetic.scm.demo;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Supplier;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.complaint.ComplaintService;
import com.cosmetic.scm.complaint.ComplaintService.ComplaintReq;
import com.cosmetic.scm.dealer.DealerService;
import com.cosmetic.scm.domain.AuditResult;
import com.cosmetic.scm.domain.AuditType;
import com.cosmetic.scm.domain.CapaSource;
import com.cosmetic.scm.domain.CapaType;
import com.cosmetic.scm.domain.ComplaintCategory;
import com.cosmetic.scm.domain.DeviationArea;
import com.cosmetic.scm.domain.DeviationLevel;
import com.cosmetic.scm.domain.FilingType;
import com.cosmetic.scm.domain.OemStage;
import com.cosmetic.scm.domain.Decision;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.Severity;
import com.cosmetic.scm.domain.SupplyMode;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.domain.StorageAreaKind;
import com.cosmetic.scm.storage.StorageMonitorService;
import com.cosmetic.scm.transport.TransportService;
import com.cosmetic.scm.integration.IntegrationService;
import com.cosmetic.scm.inventory.InventoryService;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterDtos.BomLineReq;
import com.cosmetic.scm.master.MasterDtos.BomReq;
import com.cosmetic.scm.master.MasterDtos.ItemReq;
import com.cosmetic.scm.master.MasterDtos.PartnerReq;
import com.cosmetic.scm.master.MasterDtos.PartnerView;
import com.cosmetic.scm.master.MasterDtos.WarehouseReq;
import com.cosmetic.scm.master.MasterDtos.WarehouseView;
import com.cosmetic.scm.master.MasterService;
import com.cosmetic.scm.oemportal.OemPortalService;
import com.cosmetic.scm.production.ProductionService;
import com.cosmetic.scm.production.ProductionService.CompleteReq;
import com.cosmetic.scm.production.ProductionService.CreateMoReq;
import com.cosmetic.scm.production.ProductionService.ExtMaterialReq;
import com.cosmetic.scm.production.ProductionService.MoView;
import com.cosmetic.scm.purchase.PurchaseService;
import com.cosmetic.scm.purchase.PurchaseService.CreatePoReq;
import com.cosmetic.scm.purchase.PurchaseService.PoLineReq;
import com.cosmetic.scm.purchase.PurchaseService.PoLineView;
import com.cosmetic.scm.purchase.PurchaseService.PoView;
import com.cosmetic.scm.purchase.PurchaseService.ReceiveLineReq;
import com.cosmetic.scm.purchase.PurchaseService.ReceiveReq;
import com.cosmetic.scm.quality.QualityService;
import com.cosmetic.scm.quality.QualityService.MaterialDecisionReq;
import com.cosmetic.scm.quality.QualityService.ReleaseReq;
import com.cosmetic.scm.sales.SalesService;
import com.cosmetic.scm.sales.SalesService.SoLineReq;
import com.cosmetic.scm.sales.SalesService.SoReq;
import com.cosmetic.scm.salesreturn.ReturnService;
import com.cosmetic.scm.salesreturn.ReturnService.ReturnLineReq;
import com.cosmetic.scm.salesreturn.ReturnService.ReturnReq;
import com.cosmetic.scm.mes.EquipmentService;
import com.cosmetic.scm.mes.RoutingService;
import com.cosmetic.scm.plm.FilingService;
import com.cosmetic.scm.plm.FormulaService;
import com.cosmetic.scm.qms.DeviationService;
import com.cosmetic.scm.qms.SupplierAuditService;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.serial.SerialService;
import com.cosmetic.scm.security.UserRepository;
import com.cosmetic.scm.supplierportal.SupplierPortalService;
import com.cosmetic.scm.security.UserService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * 示例数据：只在 scm.demo-data=true 且库里还没有物料时运行。
 * 通过真实业务服务走一遍主线（不直接写表），所以示例数据同样经过全部业务校验。
 * 所有日期都相对“今天”生成，任何时候启动都能得到一致的演示状态。名称均带“（示例）”。
 */
@Component
@Order(2)
@ConditionalOnProperty(name = "scm.demo-data", havingValue = "true")
@RequiredArgsConstructor
public class DemoDataLoader implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataLoader.class);
    public static final String DEMO_PASSWORD = "Demo@12345";

    private final ItemRepository itemRepository;
    private final UserRepository users;
    private final UserService userService;
    private final MasterService master;
    private final PurchaseService purchase;
    private final SupplierPortalService supplierPortal;
    private final com.cosmetic.scm.sourcing.RfqService rfqService;
    private final com.cosmetic.scm.master.RegulatoryService regulatoryService;
    private final com.cosmetic.scm.plm.ComplianceService complianceService;
    private final com.cosmetic.scm.plm.StabilityService stabilityService;
    private final com.cosmetic.scm.quality.QualitySpecService qualitySpecService;
    private final com.cosmetic.scm.oemsupply.OemSupplyService oemSupplyService;
    private final com.cosmetic.scm.oemsupply.OemResultService oemResultService;
    private final com.cosmetic.scm.production.OemReceiptService oemReceiptService;
    private final com.cosmetic.scm.plm.NpdService npdService;
    private final com.cosmetic.scm.plm.DocControlService docControlService;
    private final com.cosmetic.scm.plm.ChangeService changeService;
    private final com.cosmetic.scm.plm.ArtworkService artworkService;
    private final com.cosmetic.scm.oemcontract.OemContractService oemContractService;
    private final com.cosmetic.scm.oemsupervision.OemSupervisionService oemSupervisionService;
    private final com.cosmetic.scm.recall.RecallDrillService recallDrills;
    private final com.cosmetic.scm.attachment.AttachmentService attachments;
    private final com.cosmetic.scm.plm.RawMaterialService rawMaterials;
    private final com.cosmetic.scm.approvedlist.ApprovedMaterialService approvedMaterials;
    private final com.cosmetic.scm.sourcing.SupplyTermService supplyTerms;
    private final com.cosmetic.scm.purchase.PurchaseRequestService purchaseRequests;
    private final com.cosmetic.scm.keymaterial.KeyMaterialService keyMaterials;
    private final com.cosmetic.scm.keymaterial.RawSampleService rawSamples;
    private final QualityService quality;
    private final ProductionService production;
    private final SalesService sales;
    private final ReturnService returns;
    private final ComplaintService complaints;
    private final com.cosmetic.scm.complaint.VigilanceStaffService vigilanceStaff;
    private final OemPortalService oemPortal;
    private final com.cosmetic.scm.oemqso.OemQsoService oemQsos;
    private static final String OEM_QSO = "林清（示例）";
    private final DealerService dealers;
    private final IntegrationService integration;
    private final SerialService serials;
    private final FormulaService formulas;
    private final FilingService filings;
    private final com.cosmetic.scm.plm.ProductStandardService productStandards;
    private final com.cosmetic.scm.plm.ConsistencyReviewService consistency;
    private final DeviationService deviations;
    private final StorageMonitorService storageMonitor;
    private final TransportService transport;
    private final com.cosmetic.scm.storage.StockCheckService stockCheckService;
    private final com.cosmetic.scm.oemsupervision.OemChangeService oemChangeService;
    private final com.cosmetic.scm.supplierfile.SupplierContractService supplierContracts;
    private final com.cosmetic.scm.supplierfile.SupplierLicenseService supplierLicenses;
    private final com.cosmetic.scm.supplierfile.SupplierChangeService supplierChanges;
    private final com.cosmetic.scm.qms.RetainSiteService retainSites;
    private final com.cosmetic.scm.qms.OrgService org;
    private final com.cosmetic.scm.staff.StaffService staffService;
    private final com.cosmetic.scm.staff.TrainingService trainingService;

    /** 登记法定代表人要管理员输入密码；示例数据只在全新的库上写，这时管理员的密码就是初始密码。 */
    @org.springframework.beans.factory.annotation.Value("${scm.bootstrap-admin.password:Admin@123456}")
    private String bootstrapAdminPassword;
    private final com.cosmetic.scm.qms.RetainService retainLedger;
    private final com.cosmetic.scm.qms.RetainObservationService retainObservations;
    private final SupplierAuditService supplierAudits;
    private final RoutingService routings;
    private final com.cosmetic.scm.mes.WorkAreaService workAreas;
    private final com.cosmetic.scm.production.OwnProductionService ownProduction;
    private final EquipmentService equipment;
    private final InventoryService inventory;
    private final TimeProvider time;

    @Override
    public void run(ApplicationArguments args) {
        if (itemRepository.count() > 0) {
            return;
        }
        try {
            load();
            log.warn("已写入示例数据。示例账号密码均为 {}：purchase1 / prod1 / qa1 / qso1 / sales1 / viewer1；门户：oem1（禾川）/ dealer1（华东经销商）",
                    DEMO_PASSWORD);
        } catch (RuntimeException e) {
            log.error("示例数据写入中断，系统仍可正常使用：{}", e.getMessage(), e);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void load() {
        LocalDate t = time.today();
        user("purchase1", "采购 · 示例", Role.PURCHASE, Role.WAREHOUSE);
        user("prod1", "生产计划 · 示例", Role.PRODUCTION, Role.WAREHOUSE);
        user("qa1", "质量检验 · 示例", Role.QA);
        user("qso1", "质量安全负责人 · 示例", Role.QSO, Role.QA);
        user("sales1", "销售 · 示例", Role.SALES);
        user("viewer1", "只读 · 示例", Role.VIEWER);
        AppUser qa = users.findByUsername("qa1").orElseThrow();
        AppUser qso = users.findByUsername("qso1").orElseThrow();

        // ---------- 组织机构（检查要点第 1、3 项）：法定代表人和三个部门的书面职责；法定代表人的任职证明没传，总览会提醒 ----------
        as("admin", () -> org.registerRep(new com.cosmetic.scm.qms.OrgService.RepReq(com.cosmetic.scm.domain.LegalRepTitle.LEGAL_REP, "王总（示例）", null,
                t.minusYears(3), "按营业执照登记（示例）", bootstrapAdminPassword)));
        as("admin", () -> org.createDept(new com.cosmetic.scm.qms.OrgService.DeptReq("质量部（示例）",
                EnumSet.of(com.cosmetic.scm.domain.OrgFunction.REGISTRATION, com.cosmetic.scm.domain.OrgFunction.QUALITY,
                        com.cosmetic.scm.domain.OrgFunction.OEM, com.cosmetic.scm.domain.OrgFunction.ADVERSE),
                "qso1", List.of("qa1"), "负责注册备案资料审核、质量管理体系运行、物料和产品放行、受托生产监督、投诉和不良反应监测；"
                + "部门负责人由质量安全负责人兼任（示例）", true)));
        as("admin", () -> org.createDept(new com.cosmetic.scm.qms.OrgService.DeptReq("供应链部（示例）",
                EnumSet.of(com.cosmetic.scm.domain.OrgFunction.PURCHASE, com.cosmetic.scm.domain.OrgFunction.STORAGE),
                "purchase1", List.of("prod1"), "负责物料采购和供应商日常管理、委托单下达和发料、仓库贮存和成品运输（示例）", true)));
        as("admin", () -> org.createDept(new com.cosmetic.scm.qms.OrgService.DeptReq("销售部（示例）",
                EnumSet.of(com.cosmetic.scm.domain.OrgFunction.SALES), "sales1", List.of(),
                "负责产品销售和销售记录、退货登记、配合召回通知客户（示例）", true)));

        // ---------- 从业人员健康和培训（检查要点第 11 项第 4 点）：四个人，打样员的健康检查 20 天后到期；今年的培训计划已批准 ----------
        long sQso = staff("YG-001", "质量安全负责人（示例）", "qso1", "质量安全负责人", false, t.minusYears(3));
        long sQa = staff("YG-002", "质量检验员（示例）", "qa1", "质量检验", false, t.minusYears(2));
        long sLab = staff("YG-003", "打样员（示例）", null, "研发打样", true, t.minusMonths(20));
        long sWh = staff("YG-004", "仓库管理员（示例）", null, "仓库管理", false, t.minusYears(1));
        as("qa1", () -> staffService.registerHealth(sLab, new com.cosmetic.scm.staff.StaffService.HealthReq(t.minusMonths(20).minusDays(3), null,
                "市疾控中心（示例）", "JK-示例-01", true, null)));
        as("qa1", () -> staffService.registerHealth(sLab, new com.cosmetic.scm.staff.StaffService.HealthReq(t.plusDays(20).minusYears(1), null,
                "市疾控中心（示例）", "JK-示例-02", true, null)));
        onboard(sQso, "质量安全负责人", t.minusYears(3));
        onboard(sQa, "质量检验", t.minusYears(2));
        onboard(sLab, "研发打样", t.minusMonths(20));
        onboard(sWh, "仓库管理", t.minusYears(1));
        long plan = as("qa1", () -> trainingService.createPlan(new com.cosmetic.scm.staff.TrainingService.PlanReq(t.getYear()))).id();
        as("qa1", () -> trainingService.addItem(plan, new com.cosmetic.scm.staff.TrainingService.ItemReq(com.cosmetic.scm.domain.TrainingKind.ONBOARD,
                com.cosmetic.scm.domain.TrainingCategory.SKILL, "岗位职责和操作规程（示例）", "新入职员工", null, new BigDecimal("8"))));
        long law = as("qa1", () -> trainingService.addItem(plan, new com.cosmetic.scm.staff.TrainingService.ItemReq(com.cosmetic.scm.domain.TrainingKind.ANNUAL,
                com.cosmetic.scm.domain.TrainingCategory.LAW, "化妆品法规和质量安全主体责任（示例）", "全体员工", t, new BigDecimal("4")))).items().get(1).id();
        as("qa1", () -> trainingService.addItem(plan, new com.cosmetic.scm.staff.TrainingService.ItemReq(com.cosmetic.scm.domain.TrainingKind.ANNUAL,
                com.cosmetic.scm.domain.TrainingCategory.KNOWLEDGE, "留样观察和不良反应监测（示例）", "质量部", LocalDate.of(t.getYear(), 12, 31), new BigDecimal("4"))));
        as("qa1", () -> trainingService.submit(plan));
        as("qso1", () -> trainingService.approve(plan, new com.cosmetic.scm.staff.TrainingService.ApproveReq(DEMO_PASSWORD)));
        as("qa1", () -> trainingService.register(new com.cosmetic.scm.staff.TrainingService.SessionReq(law, com.cosmetic.scm.domain.TrainingKind.ANNUAL,
                com.cosmetic.scm.domain.TrainingCategory.LAW, "化妆品法规和质量安全主体责任（示例）", "化妆品监督管理条例、生产质量管理规范、企业主体责任（示例）",
                com.cosmetic.scm.domain.TrainingMethod.LECTURE, t, new BigDecimal("4"), "外聘讲师（示例）", "笔试", null,
                List.of(new com.cosmetic.scm.staff.TrainingService.AttendeeReq(sQso, true, "95"), new com.cosmetic.scm.staff.TrainingService.AttendeeReq(sQa, true, "90")))));

        // ---------- 主数据 ----------
        Item nia = as("admin", () -> rm("RM-NIA-001", "烟酰胺", "Niacinamide", null, 24, "180"));
        Item gly = as("admin", () -> rm("RM-GLY-002", "甘油", "Glycerin", null, 36, "12"));
        Item ha = as("admin", () -> rm("RM-HA-003", "透明质酸钠", "Sodium Hyaluronate", null, 24, "3600"));
        Item phe = as("admin", () -> rm("RM-PHE-004", "苯氧乙醇", "Phenoxyethanol", new BigDecimal("1.0"), 36, "45"));
        Item squ = as("admin", () -> rm("RM-SQU-005", "角鲨烷", "Squalane", null, 24, "260"));
        Item btl = as("admin", () -> pk("PK-BTL-001", "30ml 滴管精华瓶", "2.80"));
        Item box2 = as("admin", () -> pk("PK-BOX-002", "精华彩盒 v2", "1.20"));
        Item jar = as("admin", () -> pk("PK-JAR-003", "50g 面霜瓶", "3.50"));
        Item box4 = as("admin", () -> pk("PK-BOX-004", "面霜彩盒 v1", "1.50"));
        Item serum = as("admin", () -> fg("FG-SER-001", "烟酰胺精华液 30ml", "示例备案编号-0001", "30", "30mL", "199"));
        // 精华液的料体：分段委托时一家配制、另一家灌装。使用期限和依据是假数据
        as("admin", () -> master.createItem(new ItemReq("SF-SER-001", "烟酰胺精华液料体", ItemType.SF, "kg", null, null, false, null, null, null, true, null, null,
                null, null, null, null, serum.getId(), 30, "料体存放验证报告 VR-01（示例）")));
        Item cream = as("admin", () -> fg("FG-CRM-002", "角鲨烷修护面霜 50g", "示例备案编号-0002", "50", null, "259"));

        PartnerView hc = as("admin", () -> partner("SUP-HC", "华澄化工原料（示例）", PartnerKind.SUPPLIER,
                "示例质量体系证书 QS-118", t.plusDays(300), null, null, null, 0, true));
        PartnerView mp = as("admin", () -> partner("SUP-MP", "明瓶包装（示例）", PartnerKind.SUPPLIER,
                "示例质量体系证书 ISO-2207", t.plusDays(43), null, null, null, 0, false));
        PartnerView a3 = as("admin", () -> partner("OEM-A3", "禾川生物（示例）", PartnerKind.OEM,
                "示例生产许可证 0003", t.plusDays(240), "一般液态单元（护肤水类）；膏霜乳液单元", "A3", null, 0, false));
        // 新建的供应商和受托厂不在合格名录，首次审核合格后才能下单
        for (PartnerView p : List.of(hc, mp, a3)) {
            as("qa1", () -> supplierAudits.create(new SupplierAuditService.AuditReq(p.id(), t.minusDays(700), AuditType.INITIAL, 85, AuditResult.PASS,
                    null, "质量部 张工（示例）", t.minusDays(335), DEMO_PASSWORD, AuditResult.PASS, "质量管理制度和批记录齐全（示例）",
                    AuditResult.PASS, "两条灌装线，月产能满足计划（示例）"), qa));
        }
        PartnerView own = as("admin", () -> partner("OWN-01", "自有工厂（示例）", PartnerKind.OWN_FACTORY,
                "示例生产许可证 0101", t.plusDays(500), "膏霜乳液单元（护肤清洁类）", "OW", null, 0, false));
        PartnerView tm = as("admin", () -> partner("CUS-TM", "天猫旗舰店（示例）", PartnerKind.CUSTOMER, null, null, null, null, "电商", 50, false));
        PartnerView jd = as("admin", () -> partner("CUS-JD", "京东自营入仓（示例）", PartnerKind.CUSTOMER, null, null, null, null, "电商平台入仓", 67, false));
        as("admin", () -> partner("CUS-HD", "华东经销商（示例）", PartnerKind.CUSTOMER, null, null, null, null, "线下经销", 50, false));
        as("admin", () -> partner("CUS-SY", "私域小程序商城（示例）", PartnerKind.CUSTOMER, null, null, null, null, "私域", 33, false));

        WarehouseView main = as("admin", () -> master.createWarehouse(new WarehouseReq("WH-MAIN", "华东主仓", WarehouseKind.OWN, null)));
        as("admin", () -> master.createWarehouse(new WarehouseReq("WH-A3", "禾川寄存仓", WarehouseKind.OEM, a3.id())));
        WarehouseView rtn = as("admin", () -> master.createWarehouse(new WarehouseReq("WH-RTN", "退货隔离区", WarehouseKind.RETURN, null)));

        as("admin", () -> master.saveBom(serum.getId(), new BomReq(List.of(
                new BomLineReq(nia.getId(), new BigDecimal("0.0015"), SupplyMode.BRAND),
                new BomLineReq(gly.getId(), new BigDecimal("0.0015"), SupplyMode.OEM),
                new BomLineReq(ha.getId(), new BigDecimal("0.00003"), SupplyMode.BRAND),
                new BomLineReq(phe.getId(), new BigDecimal("0.00024"), SupplyMode.OEM),
                new BomLineReq(btl.getId(), BigDecimal.ONE, SupplyMode.BRAND),
                new BomLineReq(box2.getId(), BigDecimal.ONE, SupplyMode.BRAND)))));
        as("admin", () -> master.saveBom(cream.getId(), new BomReq(List.of(
                new BomLineReq(squ.getId(), new BigDecimal("0.005"), SupplyMode.BRAND),
                new BomLineReq(gly.getId(), new BigDecimal("0.0025"), SupplyMode.BRAND),
                new BomLineReq(phe.getId(), new BigDecimal("0.0004"), SupplyMode.BRAND),
                new BomLineReq(jar.getId(), BigDecimal.ONE, SupplyMode.BRAND),
                new BomLineReq(box4.getId(), BigDecimal.ONE, SupplyMode.BRAND)))));
        // 首版配方由质量安全负责人签批后才生效
        as("qso1", () -> formulas.approveFirst(formulas.pendingFirst().stream().map(FormulaService.FirstVersionRow::id).toList(), qso));

        // ---------- 合格物料供应商名录：供应商、物料、质量要求、生产企业；面霜彩盒的待签批 ----------
        List<com.cosmetic.scm.approvedlist.ApprovedMaterialService.EntryRef> listed = new java.util.ArrayList<>();
        for (Item i : List.of(nia, gly, ha, phe, squ)) {
            listed.add(listSource(hc, i, "含量、外观符合内控标准，每批附检验报告（示例）"));
        }
        for (Item i : List.of(btl, box2, jar)) {
            listed.add(listSource(mp, i, "外观、尺寸和印刷内容与签样一致（示例）"));
        }
        as("qso1", () -> approvedMaterials.approve(new com.cosmetic.scm.approvedlist.ApprovedMaterialService.ApproveReq(listed, DEMO_PASSWORD)));
        listSource(mp, box4, "外观、尺寸和印刷内容与签样一致（示例）");

        // ---------- 采购合同和证照：华澄有签批过的合同、一份快到期的经营许可证；明瓶还没有合同，来函说换了印刷车间 ----------
        var supplyContract = as("purchase1", () -> supplierContracts.create(new com.cosmetic.scm.supplierfile.SupplierContractService.SaveReq(hc.id(),
                com.cosmetic.scm.domain.SupplierContractKind.PURCHASE, "原料采购合同（含质量条款，示例）", "示例合同-HC-01", t.minusDays(200), t.minusDays(200), t.plusDays(165), "全部原料（示例）")));
        sampleFile("purchase1", com.cosmetic.scm.domain.OwnerType.SUPPLIER_CONTRACT, supplyContract.id(), "华澄原料采购合同扫描件（示例）.txt");
        as("purchase1", () -> supplierContracts.submit(supplyContract.id()));
        as("qso1", () -> supplierContracts.approve(supplyContract.id(), new com.cosmetic.scm.supplierfile.SupplierContractService.ApproveReq(
                EnumSet.allOf(com.cosmetic.scm.domain.SupplierContractTerm.class), DEMO_PASSWORD)));
        as("purchase1", () -> supplierLicenses.create(new com.cosmetic.scm.supplierfile.SupplierLicenseService.CreateReq(hc.id(),
                com.cosmetic.scm.domain.SupplierLicenseType.TRADE, "示例经营许可证 0118", "化工原料批发（示例）", t.minusDays(1050), t.plusDays(45), true)));
        as("purchase1", () -> supplierLicenses.create(new com.cosmetic.scm.supplierfile.SupplierLicenseService.CreateReq(mp.id(),
                com.cosmetic.scm.domain.SupplierLicenseType.BUSINESS, "示例营业执照 2207", null, t.minusDays(2000), null, false)));
        as("purchase1", () -> supplierChanges.create(new com.cosmetic.scm.supplierfile.SupplierChangeService.CreateReq(mp.id(),
                EnumSet.of(com.cosmetic.scm.domain.SupplierChangeType.SITE), com.cosmetic.scm.domain.SupplierChangeSource.NOTICE, t.minusDays(2),
                "明瓶来函：彩盒印刷搬到新车间，下个月起从新车间供货（示例）")));

        // ---------- 采购收货 ----------
        List<String> received = new java.util.ArrayList<>();
        received.addAll(buyAndReceive(hc.id(), main.id(), t.minusDays(60), null,
                line(nia, "30"), line(ha, "1"), line(squ, "60"), line(gly, "30"), line(phe, "5")));
        // 一批临近效期的旧苯氧乙醇：FEFO 会优先用掉它
        received.addAll(buyAndReceive(hc.id(), main.id(), t.minusDays(1020), t.plusDays(30), line(phe, "0.5")));
        received.addAll(buyAndReceive(mp.id(), main.id(), t.minusDays(40), null,
                line(btl, "20000"), line(box2, "20000"), line(jar, "10000"), line(box4, "10000")));
        for (String no : received) {
            Long id = inventory.batchByNo(no).getId();
            as("qa1", () -> quality.materialDecision(id, new MaterialDecisionReq(Decision.RELEASED,
                    "COA-" + no, "外观、含量与内控标准一致（示例）", DEMO_PASSWORD), qa));
        }

        // ---------- 留样地点（检查要点第 15 项）：公司住所的品质部留样室，设为默认地点，放行时不选就用它 ----------
        as("qa1", () -> retainSites.create(new com.cosmetic.scm.qms.RetainSiteService.SiteReq("RS-HQ", "品质部留样室",
                "（示例）上海市浦东新区张江路 100 号 3 楼", com.cosmetic.scm.domain.RetainSiteKind.DOMICILE, true, null, null, true, "公司住所（示例），放行时默认存放在这里")));

        if (!users.existsByUsername("oem1")) {
            userService.newUser("oem1", "禾川生物 · 生产计划（示例）", DEMO_PASSWORD, EnumSet.of(Role.OEM_PORTAL), a3.id(), false);
        }
        as("qa1", () -> oemQsos.register(a3.id(), new com.cosmetic.scm.oemqso.OemQsoService.RegisterReq(
                OEM_QSO, t.minusDays(500), "禾川任命文件（示例）")));

        // 精华液在禾川首次生产前的一致性审核（主体责任规定第十七条）。面霜在自有工厂还没审核，总览提醒
        var consistent = as("prod1", () -> consistency.create(new com.cosmetic.scm.plm.ConsistencyReviewService.CreateReq(serum.getId(), a3.id(),
                "精华液工艺规程 HC-PP-001 第 2 版（示例）", "首次委托禾川生产（示例）")));
        as("qso1", () -> consistency.review(consistent.id(), com.cosmetic.scm.plm.ConsistencyReviewService.allConform("与备案资料一致（示例）", DEMO_PASSWORD)));

        // ---------- 委托生产精华液：已放行并发货 ----------
        MoView mo1 = as("prod1", () -> production.create(new CreateMoReq(a3.id(), serum.getId(), new BigDecimal("10000"), t.minusDays(16))));
        as("prod1", () -> production.issue(mo1.id()));
        MoView done1 = reportAndComplete(mo1.id(), new CompleteReq(new BigDecimal("9950"), t.minusDays(13),
                "HC-A-01", main.id(), true, null, List.of(
                new ExtMaterialReq(gly.getId(), "HC-GL-EXT-01", new BigDecimal("15")),
                new ExtMaterialReq(phe.getId(), "YX-PE-EXT-08", new BigDecimal("2.4")))));
        Long report1 = sampleFile("qa1", com.cosmetic.scm.domain.OwnerType.MFG_ORDER, mo1.id(), "精华液 HC-A-01 出厂检验报告（示例）.txt");
        Long fg1 = inventory.batchByNo(done1.outBatchNo()).getId();
        as("qso1", () -> quality.marketRelease(fg1, new ReleaseReq(Decision.RELEASED, "QC-" + done1.outBatchNo(),
                "受托厂放行记录及出厂检验报告已审核（示例）", true, true, true, true, 6, "品质部留样室 B-01", DEMO_PASSWORD, null, null, null, List.of(report1)), qso));
        var soJd = as("sales1", () -> sales.create(new SoReq(jd.id(), main.id(), List.of(new SoLineReq(serum.getId(), new BigDecimal("2000"))))));
        as("sales1", () -> sales.create(new SoReq(tm.id(), main.id(), List.of(new SoLineReq(serum.getId(), new BigDecimal("1000"))))));

        // ---------- 第二批精华液：完工待上市放行 ----------
        MoView mo2 = as("prod1", () -> production.create(new CreateMoReq(a3.id(), serum.getId(), new BigDecimal("5000"), t.minusDays(2))));
        as("prod1", () -> production.issue(mo2.id()));
        reportAndComplete(mo2.id(), new CompleteReq(new BigDecimal("4980"), t.minusDays(2),
                "HC-A-02", main.id(), true, null, List.of(
                new ExtMaterialReq(gly.getId(), "HC-GL-EXT-01", new BigDecimal("7.5")),
                new ExtMaterialReq(phe.getId(), "YX-PE-EXT-08", new BigDecimal("1.2")))));
        sampleFile("qa1", com.cosmetic.scm.domain.OwnerType.MFG_ORDER, mo2.id(), "精华液 HC-A-02 出厂检验报告（示例）.txt");

        // ---------- 一批 14 个月前生产的老精华液（剩余效期约 61%）：京东 ≥67% 会排除它，天猫 ≥50% 会优先用它 ----------
        MoView mo0 = as("prod1", () -> production.create(new CreateMoReq(a3.id(), serum.getId(), new BigDecimal("1000"), t.minusDays(425))));
        as("prod1", () -> production.issue(mo0.id()));
        MoView done0 = reportAndComplete(mo0.id(), new CompleteReq(new BigDecimal("1000"), t.minusDays(420),
                "HC-A-00", main.id(), true, null, List.of(
                new ExtMaterialReq(gly.getId(), "HC-GL-EXT-00", new BigDecimal("1.5")),
                new ExtMaterialReq(phe.getId(), "YX-PE-EXT-05", new BigDecimal("0.24")))));
        Long report0 = sampleFile("qa1", com.cosmetic.scm.domain.OwnerType.MFG_ORDER, mo0.id(), "精华液 HC-A-00 出厂检验报告（示例）.txt");
        Long fg0 = inventory.batchByNo(done0.outBatchNo()).getId();
        as("qso1", () -> quality.marketRelease(fg0, new ReleaseReq(Decision.RELEASED, "QC-" + done0.outBatchNo(),
                "受托厂放行记录及出厂检验报告已审核（示例）", true, true, true, true, 6, "品质部留样室 B-02", DEMO_PASSWORD, null, null, null, List.of(report0)), qso));

        // ---------- 第二个留样地点：同城的华东主仓留样柜，6 天前开始存放套盒外包装，还没向药监部门报告（总览待报告） ----------
        as("qa1", () -> retainSites.create(new com.cosmetic.scm.qms.RetainSiteService.SiteReq("RS-EC", "华东主仓留样柜",
                "（示例）上海市浦东新区川沙路 200 号 2 号库", com.cosmetic.scm.domain.RetainSiteKind.OTHER_PREMISES, true, t.minusDays(6), null, false,
                "和公司住所同在浦东新区（示例）")));

        // ---------- 天猫退回 20 瓶外箱破损的精华液：在隔离区等质量处置 ----------
        as("sales1", () -> returns.create(new ReturnReq(tm.id(), rtn.id(), null, "物流外箱破损，客户拒收（示例）",
                List.of(new ReturnLineReq(fg1, new BigDecimal("20"))))));

        // ---------- 一条消费者不良反应投诉：已指定处理人，待调查、待上报 ----------
        // 质量检验员同时是投诉处理人和不良反应监测人员
        for (com.cosmetic.scm.domain.VigilanceDuty duty : com.cosmetic.scm.domain.VigilanceDuty.values()) {
            as("admin", () -> vigilanceStaff.assign(new com.cosmetic.scm.complaint.VigilanceStaffService.StaffReq(duty, "qa1",
                    "药学专业，参加过不良反应监测和投诉处理培训（示例）", t.minusYears(1))));
        }
        var adverse = as("sales1", () -> complaints.create(new ComplaintReq(t.minusDays(3), "电商平台", tm.id(), "王女士（示例）138****0000",
                serum.getId(), done1.outBatchNo(), ComplaintCategory.ADVERSE, Severity.NORMAL,
                "使用两天后面部轻微泛红、刺痛，已停用（示例）", new ComplaintService.AdverseReq(null, "本人，女，32 岁（示例）", "面部轻微泛红、刺痛（示例）",
                t.minusDays(4), t.minusDays(6), t.minusDays(4), null))));
        as("qso1", () -> complaints.assign(adverse.id(), new ComplaintService.AssignReq("qa1")));

        // ---------- 一张部分收货的采购单，产生待检批次；收货时没登记生产企业和来料验收，放行前要补登 ----------
        PoView po4 = as("purchase1", () -> purchase.create(new CreatePoReq(hc.id(), List.of(line(nia, "20"), line(gly, "50")))));
        PoLineView niaLine = po4.lines().get(0);
        as("purchase1", () -> purchase.receive(po4.id(), new ReceiveReq(List.of(new ReceiveLineReq(niaLine.id(),
                new BigDecimal("20"), "HC-NA-NEW-03", t.minusDays(18), null, main.id())))));

        // ---------- 关键原料目录（假数据，哪些是关键原料由质量部定）：烟酰胺、角鲨烷已签批，苯氧乙醇待签批；角鲨烷留了样，上面那批待检的烟酰胺还没留 ----------
        List<com.cosmetic.scm.keymaterial.KeyMaterialService.EntryRef> key = List.of(
                keyMaterial(nia, "影响美白功效宣称的主要原料（示例）", "纯度不低于 99%（示例）", "密封、避光、室温干燥处"),
                keyMaterial(squ, "对氧化敏感，直接影响产品稳定性（示例）", "纯度不低于 92%（示例）", "密封、避光、阴凉处"));
        as("qso1", () -> keyMaterials.approve(new com.cosmetic.scm.keymaterial.KeyMaterialService.ApproveReq(key, DEMO_PASSWORD)));
        keyMaterial(phe, "防腐剂，有使用上限（示例）", "纯度不低于 99%（示例）", "密封、避光、室温处");
        var squBatch = received.stream().map(inventory::batchByNo).filter(b -> b.getItemId().equals(squ.getId())).findFirst().orElseThrow();
        as("qa1", () -> rawSamples.take(squBatch.getId(), new com.cosmetic.scm.keymaterial.RawSampleService.TakeReq(new BigDecimal("0.1"), main.id(),
                "品质部留样室 原料柜 02", null, null, true)));

        // ---------- 门户账号：禾川的代工厂门户、华东经销商的订货门户 ----------
        PartnerView hd = as("admin", () -> master.listPartners().stream().filter(p -> "CUS-HD".equals(p.code())).findFirst().orElseThrow());
        if (!users.existsByUsername("dealer1")) {
            userService.newUser("dealer1", "华东经销商 · 采购（示例）", DEMO_PASSWORD, EnumSet.of(Role.DEALER), hd.id(), false);
        }
        if (!users.existsByUsername("sup1")) {
            userService.newUser("sup1", "华澄化工 · 销售（示例）", DEMO_PASSWORD, EnumSet.of(Role.SUPPLIER_PORTAL), hc.id(), false);
        }
        if (!users.existsByUsername("finance1")) {
            userService.newUser("finance1", "财务 · 示例", DEMO_PASSWORD, EnumSet.of(Role.FINANCE), null, false);
        }
        // 法规目录：只是演示功能的假数据，不是法规原文。真实内容要按官方发布的版本导入
        String demoSource = "示例数据，不是法规原文";
        as("qa1", () -> regulatoryService.importRows(new com.cosmetic.scm.master.RegulatoryService.ImportReq(List.of(
                new com.cosmetic.scm.master.RegulatoryService.RowReq(com.cosmetic.scm.domain.RegulatedCatalog.RESTRICTED, "Phenoxyethanol", "苯氧乙醇", null, new BigDecimal("1.0"), "（示例）", demoSource),
                new com.cosmetic.scm.master.RegulatoryService.RowReq(com.cosmetic.scm.domain.RegulatedCatalog.BANNED, "Demo Banned Substance", "示例禁用物质", null, null, "（示例）", demoSource),
                // 90 天后施行的一版：演示提前核对，现行的上限不变
                new com.cosmetic.scm.master.RegulatoryService.RowReq(com.cosmetic.scm.domain.RegulatedCatalog.RESTRICTED, "Phenoxyethanol", "苯氧乙醇", null, new BigDecimal("0.5"), "（示例）", demoSource, null, t.plusDays(90))), false)));
        // 原料资料：甘油已签批；苯氧乙醇是复配原料，待签批；其余原料还没登记。组成是演示用的，不是真实产品
        var glycerin = as("purchase1", () -> rawMaterials.register(gly.getId(), new com.cosmetic.scm.plm.RawMaterialService.RegisterReq(com.cosmetic.scm.domain.RawMaterialKind.SINGLE,
                "示例油脂化工", "甘油 99（示例）", "含量 ≥ 99%（示例）", "安全信息 2026 版（示例）", null, null, List.of())));
        sampleFile("purchase1", com.cosmetic.scm.domain.OwnerType.RAW_MATERIAL, glycerin.id(), "甘油安全信息（示例）.txt");
        as("qso1", () -> rawMaterials.approve(gly.getId(), glycerin.id(), new com.cosmetic.scm.plm.RawMaterialService.ApproveReq(DEMO_PASSWORD)));
        var preservative = as("purchase1", () -> rawMaterials.register(phe.getId(), new com.cosmetic.scm.plm.RawMaterialService.RegisterReq(com.cosmetic.scm.domain.RawMaterialKind.COMPOUND,
                "示例防腐剂厂", "复配防腐剂 P9（示例）", null, "安全信息 V3（示例）", "建议添加量 0.5%–1.0%（示例）", null, List.of(
                new com.cosmetic.scm.plm.RawMaterialService.ComponentReq("苯氧乙醇", "Phenoxyethanol", null, new BigDecimal("90"), new BigDecimal("92")),
                new com.cosmetic.scm.plm.RawMaterialService.ComponentReq("乙基己基甘油", "Ethylhexylglycerin", null, new BigDecimal("10"), null)))));
        sampleFile("purchase1", com.cosmetic.scm.domain.OwnerType.RAW_MATERIAL, preservative.id(), "复配防腐剂安全信息（示例）.txt");
        // 合规资料：精华液的安全评估和标签已签批，面霜还没有
        for (var type : List.of(com.cosmetic.scm.domain.ComplianceDocType.SAFETY, com.cosmetic.scm.domain.ComplianceDocType.LABEL)) {
            var doc = as("qa1", () -> complianceService.create(new com.cosmetic.scm.plm.ComplianceService.CreateReq(serum.getId(), type, null, "精华液" + type.getLabel() + "（示例）", null, "质量部（示例）", t.minusDays(30), null)));
            sampleFile("qa1", com.cosmetic.scm.domain.OwnerType.COMPLIANCE_DOC, doc.id(), "精华液" + type.getLabel() + "（示例）.txt");
            as("qso1", () -> complianceService.approve(doc.id(), new com.cosmetic.scm.plm.ComplianceService.ApproveReq(DEMO_PASSWORD)));
        }
        // 检验报告和功效依据：精华液宣称保湿，都已签批、摘要已公布；面霜登记了保湿和修护，还缺报告。机构和编号是示例，不是真实报告
        as("qa1", () -> { complianceService.saveClaims(serum.getId(), new com.cosmetic.scm.plm.ComplianceService.ClaimsReq(List.of(
                new com.cosmetic.scm.plm.ComplianceService.ClaimReq(com.cosmetic.scm.domain.EfficacyClaim.MOISTURIZING, null, false, false)))); return null; });
        as("qa1", () -> { complianceService.saveClaims(cream.getId(), new com.cosmetic.scm.plm.ComplianceService.ClaimsReq(List.of(
                new com.cosmetic.scm.plm.ComplianceService.ClaimReq(com.cosmetic.scm.domain.EfficacyClaim.MOISTURIZING, null, false, false),
                new com.cosmetic.scm.plm.ComplianceService.ClaimReq(com.cosmetic.scm.domain.EfficacyClaim.REPAIRING, null, false, false)))); return null; });
        var testReport = as("qa1", () -> complianceService.create(new com.cosmetic.scm.plm.ComplianceService.CreateReq(serum.getId(), com.cosmetic.scm.domain.ComplianceDocType.TEST_REPORT, null,
                "精华液备案检验（示例）", null, "示例检验机构", t.minusDays(40), null, new com.cosmetic.scm.plm.EvidenceLines.EvidenceReq(a3.id(), "SAMPLE-01（示例）", List.of(
                new com.cosmetic.scm.plm.EvidenceLines.TestReq(com.cosmetic.scm.domain.TestCategory.MICRO_CHEM, com.cosmetic.scm.domain.TestOutcome.PASS, com.cosmetic.scm.domain.LabKind.REGISTERED,
                        "示例检验机构", "WL-示例-001", t.minusDays(40), null, "菌落总数、汞、铅、砷、镉等（示例）"),
                new com.cosmetic.scm.plm.EvidenceLines.TestReq(com.cosmetic.scm.domain.TestCategory.TOXICOLOGY, com.cosmetic.scm.domain.TestOutcome.WAIVED, null,
                        null, null, null, com.cosmetic.scm.domain.WaiverBasis.GENERAL_ASSESSED, "受托厂有生产许可证，安全评估结论为安全（示例）")), null, null, null))));
        var efficacy = as("qa1", () -> complianceService.create(new com.cosmetic.scm.plm.ComplianceService.CreateReq(serum.getId(), com.cosmetic.scm.domain.ComplianceDocType.EFFICACY, null,
                "精华液保湿功效评价（示例）", null, "示例评价机构", t.minusDays(35), null, new com.cosmetic.scm.plm.EvidenceLines.EvidenceReq(null, null, null, List.of(
                new com.cosmetic.scm.plm.EvidenceLines.EvalReq(com.cosmetic.scm.domain.EfficacyClaim.MOISTURIZING, List.of(com.cosmetic.scm.domain.EvalMethod.HUMAN), com.cosmetic.scm.domain.LabKind.OTHER,
                        "示例评价机构", com.cosmetic.scm.domain.MethodSource.OTHER_CN, "GX-示例-001", "使用后皮肤水分含量提高（示例）")), null, null))));
        for (var doc : List.of(testReport, efficacy)) {
            sampleFile("qa1", com.cosmetic.scm.domain.OwnerType.COMPLIANCE_DOC, doc.id(), doc.title() + ".txt");
            as("qso1", () -> complianceService.approve(doc.id(), new com.cosmetic.scm.plm.ComplianceService.ApproveReq(DEMO_PASSWORD)));
        }
        as("qa1", () -> complianceService.publishSummary(efficacy.id(), new com.cosmetic.scm.plm.ComplianceService.SummaryReq(t.minusDays(30), "备案平台产品页（示例）")));
        // 稳定性：精华液长期试验进行到 3 个月，6 个月的还没到；面霜加速试验 1 个月的快到期了。样品是示例，不是真实结果
        var stabilityTests = List.of(new com.cosmetic.scm.plm.StabilityService.TestReq("外观", null, null, null, "无分层、无变色（示例）"),
                new com.cosmetic.scm.plm.StabilityService.TestReq("pH", null, new BigDecimal("5"), new BigDecimal("7"), "（示例）"));
        var longTerm = as("qa1", () -> stabilityService.create(new com.cosmetic.scm.plm.StabilityService.CreateReq(serum.getId(), com.cosmetic.scm.domain.StabilityType.LONG_TERM, null, null, "小试样品（示例）", "室温（示例）", t.minusMonths(3),
                List.of(new com.cosmetic.scm.plm.StabilityService.TimepointReq(0, 0), new com.cosmetic.scm.plm.StabilityService.TimepointReq(3, 0), new com.cosmetic.scm.plm.StabilityService.TimepointReq(6, 0)), stabilityTests, null)));
        for (int i = 0; i < 2; i++) {
            var pull = longTerm.pulls().get(i);
            var ph = i == 0 ? "6.1" : "6.0";
            as("qa1", () -> stabilityService.record(longTerm.study().id(), pull.id(), new com.cosmetic.scm.plm.StabilityService.RecordReq(pull.dueDate(), List.of(
                    new com.cosmetic.scm.plm.StabilityService.ResultReq(longTerm.tests().get(0).id(), null, "正常（示例）", true),
                    new com.cosmetic.scm.plm.StabilityService.ResultReq(longTerm.tests().get(1).id(), new BigDecimal(ph), null, null)), null)));
        }
        as("qa1", () -> stabilityService.create(new com.cosmetic.scm.plm.StabilityService.CreateReq(cream.getId(), com.cosmetic.scm.domain.StabilityType.ACCELERATED, null, null, "小试样品（示例）", "高温（示例）", t.minusMonths(1).plusDays(5),
                List.of(new com.cosmetic.scm.plm.StabilityService.TimepointReq(1, 0), new com.cosmetic.scm.plm.StabilityService.TimepointReq(3, 0)), stabilityTests, null)));
        // 质量标准：角鲨烷已生效，面霜的待签批。项目和限度是示例，不是真实标准
        var squSpec = as("qa1", () -> qualitySpecService.create(new com.cosmetic.scm.quality.QualitySpecService.CreateReq(squ.getId(), "首版（示例）", List.of(
                new com.cosmetic.scm.quality.QualitySpecService.LineReq("外观", "目测（示例）", null, null, null, "无色透明液体（示例）", false),
                new com.cosmetic.scm.quality.QualitySpecService.LineReq("含量", "（示例）", "%", new BigDecimal("98"), null, null, true)),
                "每批随机取 1 桶，取样 50 g（示例）", null)));
        as("qso1", () -> qualitySpecService.approve(squSpec.id(), new com.cosmetic.scm.quality.QualitySpecService.ApproveReq(DEMO_PASSWORD)));
        // 品牌供料的包材验收标准：精华瓶、精华彩盒已生效，禾川在门户确认了精华瓶，彩盒还没确认（检查要点第 12 项）
        var btlSpec = as("qa1", () -> qualitySpecService.create(new com.cosmetic.scm.quality.QualitySpecService.CreateReq(btl.getId(), "首版（示例）", List.of(
                new com.cosmetic.scm.quality.QualitySpecService.LineReq("外观", "目测（示例）", null, null, null, "无裂纹、无毛刺（示例）", false),
                new com.cosmetic.scm.quality.QualitySpecService.LineReq("满口容量", "（示例）", "mL", new BigDecimal("30"), new BigDecimal("33"), null, false)),
                "每批随机取 20 件（示例）", null)));
        as("qso1", () -> qualitySpecService.approve(btlSpec.id(), new com.cosmetic.scm.quality.QualitySpecService.ApproveReq(DEMO_PASSWORD)));
        var boxSpec = as("qa1", () -> qualitySpecService.create(new com.cosmetic.scm.quality.QualitySpecService.CreateReq(box2.getId(), "首版（示例）", List.of(
                new com.cosmetic.scm.quality.QualitySpecService.LineReq("印刷内容", "对照签样（示例）", null, null, null, "与签样一致（示例）", false)), null, null)));
        as("qso1", () -> qualitySpecService.approve(boxSpec.id(), new com.cosmetic.scm.quality.QualitySpecService.ApproveReq(DEMO_PASSWORD)));
        as("qa1", () -> qualitySpecService.create(new com.cosmetic.scm.quality.QualitySpecService.CreateReq(cream.getId(), "首版（示例）", List.of(
                new com.cosmetic.scm.quality.QualitySpecService.LineReq("外观", "目测（示例）", null, null, null, "膏体细腻（示例）", false, true),
                new com.cosmetic.scm.quality.QualitySpecService.LineReq("pH", "（示例）", null, new BigDecimal("5"), new BigDecimal("7"), null, false, true)), null, null)));
        // 新品立项：面膜待管理员批准；面霜在开发中，做过一次小试，上市检查还差资料、稳定性和中试
        as("qa1", () -> npdService.create(new com.cosmetic.scm.plm.NpdService.CreateReq("舒缓修护面膜（示例）", "面膜", com.cosmetic.scm.domain.FilingType.GENERAL,
                "保湿（示例）", t.plusMonths(6), null)));
        var npdCream = as("qa1", () -> npdService.create(new com.cosmetic.scm.plm.NpdService.CreateReq("角鲨烷修护面霜（示例）", "面霜", com.cosmetic.scm.domain.FilingType.GENERAL,
                "保湿、修护（示例）", t.plusMonths(2), null)));
        as("admin", () -> npdService.approve(npdCream.project().id()));
        as("qa1", () -> npdService.link(npdCream.project().id(), new com.cosmetic.scm.plm.NpdService.LinkReq(cream.getId())));
        as("prod1", () -> npdService.addTrial(npdCream.project().id(), new com.cosmetic.scm.plm.NpdService.TrialReq(com.cosmetic.scm.domain.TrialKind.LAB, t.minusDays(20),
                null, "2 kg", com.cosmetic.scm.domain.TrialResult.PASS, "肤感和稳定性初步观察正常（示例）")));
        // 受控文件：一份 SOP 待签批（签批前要上传文件）；变更：换甘油供应商，待质量评估
        as("qa1", () -> docControlService.create(new com.cosmetic.scm.plm.DocControlService.CreateReq("SOP-QA-001", "物料检验放行操作规程（示例）",
                com.cosmetic.scm.domain.DocCategory.SOP, "质量部", 24, "首版（示例）", null, null, java.util.Set.of("MATERIAL_RELEASE", "INCOMING_CHECK"))));
        as("purchase1", () -> changeService.create(new com.cosmetic.scm.plm.ChangeService.CreateReq("甘油增加第二供应商（示例）", com.cosmetic.scm.domain.ChangeType.MATERIAL,
                "降低单一来源风险（示例）", "引入第二家甘油供应商，规格不变（示例）", "精华液、面霜")));
        // 委托生产合同：禾川的合同已登记待签批（签批前要上传扫描件），所以在做的委托单暂时没有合同依据
        var contract = as("purchase1", () -> oemContractService.create(new com.cosmetic.scm.oemcontract.OemContractService.SaveReq(a3.id(),
                "委托加工合同及质量协议（示例）", "示例合同编号 HC-2026-01", t.minusDays(3), t.minusDays(3), t.plusYears(1).minusDays(4),
                com.cosmetic.scm.domain.ContractSupply.MIXED, com.cosmetic.scm.domain.ContractSupply.BRAND, List.of(serum.getId(), cream.getId()),
                "受托方代采的原料须提供每批检验报告（示例）", com.cosmetic.scm.domain.RecordKeeper.BRAND)));
        as("purchase1", () -> oemContractService.submit(contract.id()));
        // 标签设计稿：面霜瓶的第一版待评审（批准前要上传设计稿文件）
        as("qa1", () -> artworkService.create(new com.cosmetic.scm.plm.ArtworkService.CreateReq(jar.getId(), cream.getId(), "首版设计稿（示例）", null,
                com.cosmetic.scm.domain.LabelMakerMark.LISTED, List.of(new com.cosmetic.scm.plm.ArtworkService.MakerReq(own.id(), null)))));
        // 询价：邀请两家，华澄已报价。截止前内部看不到价格
        var rfq = as("purchase1", () -> rfqService.create(new com.cosmetic.scm.sourcing.RfqService.CreateRfqReq("透明质酸钠年度询价（示例）", t.plusDays(7), List.of(hc.id(), mp.id()),
                List.of(new com.cosmetic.scm.sourcing.RfqService.RfqLineReq(ha.getId(), new BigDecimal("20"))))));
        as("sup1", () -> rfqService.submitQuote(rfq.id(), new com.cosmetic.scm.sourcing.RfqService.QuoteReq(List.of(new com.cosmetic.scm.sourcing.RfqService.QuoteLineReq(
                rfq.lines().get(0).id(), new BigDecimal("880"), new BigDecimal("13"), 7, t.plusDays(30), "（示例）")), rfq.roundNo())));
        // 供应商门户：一张待回复的采购单，一张已确认并发了送货通知的
        as("purchase1", () -> purchase.create(new CreatePoReq(hc.id(), List.of(line(ha, "2")), t.plusDays(10))));
        PoView shippedPo = as("purchase1", () -> purchase.create(new CreatePoReq(hc.id(), List.of(line(gly, "10")), t.plusDays(5))));
        as("sup1", () -> supplierPortal.promise(shippedPo.id(), new SupplierPortalService.PromiseReq(t.plusDays(6), "（示例）")));
        as("sup1", () -> supplierPortal.createShipment(shippedPo.id(), new SupplierPortalService.ShipmentReq(t, "物流单号 SF1234（示例）",
                List.of(new SupplierPortalService.ShipmentLineReq(shippedPo.lines().get(0).id(), new BigDecimal("10"), "HC-GLY-DEMO-01", t.minusDays(3), null)))));

        // ---------- 第三张委托单：已发料，受托厂已在门户接单排产，等它申报完工 ----------
        MoView mo4 = as("prod1", () -> production.create(new CreateMoReq(a3.id(), serum.getId(), new BigDecimal("3000"), t.plusDays(10))));
        as("prod1", () -> production.issue(mo4.id()));
        as("oem1", () -> oemPortal.addProgress(mo4.id(), new OemPortalService.ProgressReq(OemStage.CONFIRMED, t.plusDays(9), "已收到品牌方发料（示例）")));
        as("oem1", () -> oemPortal.addProgress(mo4.id(), new OemPortalService.ProgressReq(OemStage.SCHEDULED, null, "排在 3 号灌装线（示例）")));
        as("oem1", () -> oemSupplyService.ack(btlSpec.id(), new com.cosmetic.scm.oemsupply.OemSupplyService.PortalAckReq("已发给来料检验（示例）")));
        // 到货签收：禾川签收了一批（数量相符），其余的还没签收
        var arrived = oemReceiptService.waiting(a3.id()).stream().filter(w -> w.moId().equals(mo4.id())).toList();
        as("oem1", () -> {
            oemReceiptService.signInPortal(mo4.id(), new com.cosmetic.scm.production.OemReceiptService.SignReq(t,
                    List.of(new com.cosmetic.scm.production.OemReceiptService.LineReq(arrived.get(0).issueId(), arrived.get(0).sentQty(), false, null))));
            return null;
        });
        // 验收结果：禾川在门户确认了第一批来料，其余的还没确认
        as("oem1", () -> oemResultService.ack(new com.cosmetic.scm.oemsupply.OemResultService.PortalReq(List.of(oemResultService.mine().get(0).batchId()))));

        // ---------- 受托厂条件变化：禾川告知新增一条灌装线，等质量安全负责人评估 ----------
        as("prod1", () -> oemChangeService.create(new com.cosmetic.scm.oemsupervision.OemChangeService.CreateReq(a3.id(), EnumSet.of(com.cosmetic.scm.domain.OemChangeType.EQUIPMENT),
                com.cosmetic.scm.domain.OemChangeSource.FACTORY_NOTICE, t.minusDays(1), "禾川来函：灌装车间新增一条灌装线，计划下月用于本公司产品（示例）")));

        // ---------- 受托生产监督：第一批精华液驻厂监督（一个一般问题当场纠正）已审核；第二批的批记录调阅已提交，等质量安全负责人审核 ----------
        var sv1 = as("qa1", () -> oemSupervisionService.create(new com.cosmetic.scm.oemsupervision.OemSupervisionService.SaveReq(a3.id(), mo1.id(),
                com.cosmetic.scm.domain.SupervisionMethod.ON_SITE, t.minusDays(14), List.of(com.cosmetic.scm.domain.SupervisionScope.MATERIAL,
                com.cosmetic.scm.domain.SupervisionScope.PROCESS, com.cosmetic.scm.domain.SupervisionScope.ENVIRONMENT), "品牌方 QA（示例）；禾川 QA 主管（示例）",
                "核对投料物料的批号和称量记录，配制、灌装按工艺规程执行，灌装间洁净度和压差在规定范围内（示例）")));
        as("qa1", () -> oemSupervisionService.addFinding(sv1.id(), new com.cosmetic.scm.oemsupervision.OemSupervisionService.FindingReq(
                com.cosmetic.scm.domain.FindingSeverity.MINOR, "灌装间压差记录漏填一次（示例）", "已要求当班补记并签名确认（示例）")));
        as("qa1", () -> oemSupervisionService.submit(sv1.id()));
        as("qso1", () -> oemSupervisionService.confirm(sv1.id(), new com.cosmetic.scm.oemsupervision.OemSupervisionService.ConfirmReq("同意（示例）", DEMO_PASSWORD)));
        var sv2 = as("qa1", () -> oemSupervisionService.create(new com.cosmetic.scm.oemsupervision.OemSupervisionService.SaveReq(a3.id(), mo2.id(),
                com.cosmetic.scm.domain.SupervisionMethod.RECORD_REVIEW, t.minusDays(1), List.of(com.cosmetic.scm.domain.SupervisionScope.TESTING,
                com.cosmetic.scm.domain.SupervisionScope.RELEASE, com.cosmetic.scm.domain.SupervisionScope.RECORDS), null,
                "调阅第二批精华液的批生产记录、出厂检验报告和出厂放行记录，记录完整（示例）")));
        as("qa1", () -> oemSupervisionService.submit(sv2.id()));

        // ---------- 召回演练：第一批精华液做过一次模拟召回，客户、受托厂和仓库都联系上，已审核 ----------
        var rd = as("qa1", () -> recallDrills.start(new com.cosmetic.scm.recall.RecallDrillService.StartReq(done1.outBatchNo(),
                "假设消费者投诉这批精华液有异味，需要确定在外数量和去向（示例）", 24)));
        for (var l : rd.lines()) {
            as("qa1", () -> recallDrills.record(rd.id(), l.id(), new com.cosmetic.scm.recall.RecallDrillService.RecordReq(
                    com.cosmetic.scm.domain.DrillResult.REACHED, l.target() == com.cosmetic.scm.domain.DrillTarget.WAREHOUSE ? l.expectedQty() : null, null,
                    l.target() == com.cosmetic.scm.domain.DrillTarget.FACTORY ? "受托厂确认可以立即停止生产（示例）" : "电话联系，对接人确认（示例）")));
        }
        as("qa1", () -> recallDrills.submit(rd.id(), new com.cosmetic.scm.recall.RecallDrillService.SubmitReq(
                "所有收货客户和受托厂都能联系上，仓库实盘和账面一致（示例）")));
        as("qso1", () -> recallDrills.review(rd.id(), new com.cosmetic.scm.recall.RecallDrillService.ReviewReq("同意（示例）", DEMO_PASSWORD)));

        // ---------- 留样观察：两批放行的精华液留样今天观察过一次，外观、色泽、气味、包装都正常 ----------
        var heldIds = as("qa1", () -> retainLedger.list()).stream().filter(x -> x.status() == com.cosmetic.scm.domain.RetainStatus.HELD)
                .map(com.cosmetic.scm.qms.RetainService.SampleView::id).toList();
        as("qa1", () -> retainObservations.observe(new com.cosmetic.scm.qms.RetainObservationService.ObserveReq(t,
                java.util.Set.of(com.cosmetic.scm.domain.RetainCheck.APPEARANCE, com.cosmetic.scm.domain.RetainCheck.COLOR,
                        com.cosmetic.scm.domain.RetainCheck.ODOR, com.cosmetic.scm.domain.RetainCheck.SEAL),
                heldIds.stream().map(id -> new com.cosmetic.scm.qms.RetainObservationService.Entry(id, com.cosmetic.scm.domain.RetainObservationResult.NORMAL,
                        "液体澄清均匀，无分层、变色、异味（示例）")).toList())));

        // ---------- 经销商在门户提交的一张订货单，等销售审核 ----------
        as("dealer1", () -> dealers.submit(new DealerService.OrderReq(t.plusDays(5), "补货（示例）",
                List.of(new DealerService.LineReq(serum.getId(), new BigDecimal("200"))))));

        // ---------- 天猫 ERP 推来一单面霜，此时还没有面霜库存：出库失败，面霜放行后可在“电商对接”里重试 ----------
        as("admin", () -> integration.receive(new IntegrationService.PushReq("TMALL", "CUS-TM", null, List.of(
                new IntegrationService.PushOrder("TM-DEMO-0001", t.atTime(10, 0),
                        List.of(new IntegrationService.PushLine("FG-CRM-002", new BigDecimal("2"))))))));

        // ---------- 第一批精华液生成 20 个一物一码，可在“一物一码”里导出、在扫码页查询 ----------
        as("qa1", () -> serials.generate(new SerialService.GenerateReq(done1.outBatchNo(), 20)));

        // ---------- 配方与备案：精华液有一个提高透明质酸钠用量的变更，备案还在途，所以暂时不能签批生效 ----------
        FormulaService.VersionView v2 = as("admin", () -> formulas.createDraft(serum.getId(), new FormulaService.DraftReq(
                "透明质酸钠由 0.1% 提到 0.17%，改善肤感（示例）", List.of(
                new BomLineReq(nia.getId(), new BigDecimal("0.0015"), SupplyMode.BRAND),
                new BomLineReq(gly.getId(), new BigDecimal("0.0015"), SupplyMode.OEM),
                new BomLineReq(ha.getId(), new BigDecimal("0.00005"), SupplyMode.BRAND),
                new BomLineReq(phe.getId(), new BigDecimal("0.00024"), SupplyMode.OEM),
                new BomLineReq(btl.getId(), BigDecimal.ONE, SupplyMode.BRAND),
                new BomLineReq(box2.getId(), BigDecimal.ONE, SupplyMode.BRAND)))));
        as("admin", () -> formulas.submit(v2.id()));
        // 精华液照备案凭证登记了禾川；面霜还没登记，总览会提醒
        FilingService.FilingView filing1 = filings.listByItem(serum.getId()).get(0);
        as("qso1", () -> filings.declareFactories(filing1.id(), new FilingService.FactoriesReq(List.of(a3.id()), "按备案凭证核对（示例）", DEMO_PASSWORD)));
        // 精华液的执行标准已签批，按备案凭证登记到现行备案；面霜还没有，总览会提醒
        var batchTest = List.of(com.cosmetic.scm.domain.ControlMeasure.BATCH_TEST);
        var fullTest = List.of(com.cosmetic.scm.domain.ControlMeasure.FULL_TEST, com.cosmetic.scm.domain.ControlMeasure.MATERIAL);
        var sensory = com.cosmetic.scm.domain.StandardSection.SENSORY;
        var micro = com.cosmetic.scm.domain.StandardSection.MICRO_CHEM;
        var serumStandard = as("admin", () -> productStandards.create(new com.cosmetic.scm.plm.ProductStandardService.CreateReq(serum.getId(), formulas.list().stream().filter(x -> x.fgItemId().equals(serum.getId()) && x.status() == com.cosmetic.scm.domain.FormulaStatus.EFFECTIVE).findFirst().orElseThrow().id(), List.of(
                new com.cosmetic.scm.plm.ProductStandardService.IngredientReq(nia.getId(), "皮肤调理剂（示例）"),
                new com.cosmetic.scm.plm.ProductStandardService.IngredientReq(gly.getId(), "保湿剂（示例）"),
                new com.cosmetic.scm.plm.ProductStandardService.IngredientReq(ha.getId(), "保湿剂（示例）"),
                new com.cosmetic.scm.plm.ProductStandardService.IngredientReq(phe.getId(), "防腐剂（示例）")),
                "水相原料加热溶解，降温后加入其余原料，搅拌均匀，检验合格后灌装（示例）", List.of(
                new com.cosmetic.scm.plm.ProductStandardService.LineReq(sensory, "颜色", null, null, null, "无色至微黄色（示例）", List.of(), null),
                new com.cosmetic.scm.plm.ProductStandardService.LineReq(sensory, "性状", null, null, null, "透明液体（示例）", List.of(), null),
                new com.cosmetic.scm.plm.ProductStandardService.LineReq(sensory, "气味", null, null, null, "无异味（示例）", List.of(), null),
                new com.cosmetic.scm.plm.ProductStandardService.LineReq(micro, "pH", new BigDecimal("5"), new BigDecimal("7"), null, null, batchTest, "每批灌装前取样（示例）"),
                new com.cosmetic.scm.plm.ProductStandardService.LineReq(micro, "微生物", null, null, null, "符合企业内控标准（示例）", batchTest, null),
                new com.cosmetic.scm.plm.ProductStandardService.LineReq(micro, "重金属", null, null, null, "符合企业内控标准（示例）", fullTest, "每年全项检验一次（示例）")),
                "取适量涂抹于面部，轻轻按摩至吸收（示例）", "避免接触眼睛，如有不适请停用（示例）", "阴凉干燥处，避免阳光直射（示例）", serum.getShelfMonths(), "开封后 6 个月内用完（示例）", "按备案资料录入（示例）")));
        as("qso1", () -> productStandards.approve(serumStandard.id(), new com.cosmetic.scm.plm.ProductStandardService.ApproveReq(DEMO_PASSWORD)));
        as("qso1", () -> filings.declareStandard(filing1.id(), new FilingService.StandardReq(serumStandard.id(), "按备案资料核对（示例）", DEMO_PASSWORD)));
        FilingService.FilingView filing2 = as("admin", () -> filings.create(new FilingService.FilingReq(serum.getId(), FilingType.GENERAL,
                com.cosmetic.scm.domain.FilingApplyKind.CHANGE, v2.id(), "配方变更备案（示例）",
                List.of(new com.cosmetic.scm.plm.FilingContents.ChangeReq(com.cosmetic.scm.domain.FilingChangeItem.FORMULA, "透明质酸钠由 0.1% 提到 0.17%（示例）")), null)));
        sampleFile("admin", com.cosmetic.scm.domain.OwnerType.PRODUCT_FILING, filing2.id(), "精华液配方变更备案资料（示例）.txt");
        as("qso1", () -> filings.review(filing2.id(), com.cosmetic.scm.plm.FilingReviews.allPass(com.cosmetic.scm.domain.FilingReviewSubject.FILING,
                "资料齐全，与配方 V2 一致（示例）", DEMO_PASSWORD)));
        as("admin", () -> filings.submit(filing2.id(), new FilingService.SubmitReq(t)));

        // ---------- 质量体系：供应商审核（明瓶快到期）、一条微小偏差和它的预防措施 ----------
        as("qa1", () -> supplierAudits.create(new SupplierAuditService.AuditReq(hc.id(), t.minusDays(60), AuditType.ROUTINE, 92, AuditResult.PASS,
                null, "质量部 张工（示例）", t.plusDays(305), DEMO_PASSWORD), qa));
        as("qa1", () -> supplierAudits.create(new SupplierAuditService.AuditReq(mp.id(), t.minusDays(340), AuditType.ROUTINE, 78, AuditResult.CONDITIONAL,
                "来料检验记录不完整，已要求整改（示例）", "质量部 张工（示例）", t.plusDays(25), DEMO_PASSWORD), qa));
        as("qa1", () -> supplierAudits.create(new SupplierAuditService.AuditReq(a3.id(), t.minusDays(120), AuditType.ROUTINE, 88, AuditResult.PASS,
                null, "质量安全负责人（示例）", t.plusDays(245), DEMO_PASSWORD, AuditResult.PASS, "抽查 3 批批生产记录，偏差和放行按制度执行（示例）",
                AuditResult.PASS, "乳化、灌装设备在校准期内，产能有余量（示例）"), qa));
        DeviationService.DeviationView dv = as("prod1", () -> deviations.create(new DeviationService.DeviationReq(t.minusDays(1), DeviationArea.WAREHOUSE, DeviationLevel.MINOR,
                null, "华东主仓温湿度记录缺失一天（示例）", "记录仪电池耗尽，缺少一天的数据；前后两天均在规定范围内（示例）", "更换电池并补充人工记录（示例）", t.plusDays(14))));
        as("qa1", () -> deviations.createCapa(new DeviationService.CapaReq(CapaSource.DEVIATION, null, dv.id(), CapaType.PREVENTIVE,
                "把记录仪电量纳入每周点检（示例）", "仓库主管（示例）", t.plusDays(21))));

        // ---------- 贮存区域和温湿度记录：主仓常温区 5 天前下午超温、第二天下午恢复（生成一份偏差）；留样室都在范围内 ----------
        var whArea = as("qa1", () -> storageMonitor.createArea(new StorageMonitorService.AreaReq("WH-MAIN-A", "华东主仓常温区（示例）", StorageAreaKind.WAREHOUSE, main.id(),
                new BigDecimal("10"), new BigDecimal("30"), null, new BigDecimal("75"), true, t.minusDays(14), null, "范围为示例，请按产品标签的贮存条件设定")));
        var rsArea = as("qa1", () -> storageMonitor.createArea(new StorageMonitorService.AreaReq("RS-01", "品质部留样室", StorageAreaKind.RETAIN, null,
                new BigDecimal("10"), new BigDecimal("30"), new BigDecimal("35"), new BigDecimal("75"), true, t.minusDays(14), null, "（示例）留样地点写“品质部留样室 B-01”这类的都算这个区域")));
        for (var area : List.of(whArea, rsArea)) {
            List<StorageMonitorService.ImportRow> rows = new ArrayList<>();
            for (int d = 14; d >= 1; d--) {
                for (int hour : new int[] {9, 16}) {
                    BigDecimal temp = new BigDecimal(hour == 9 ? "20.5" : "24.0").add(BigDecimal.valueOf(d % 3 * 8, 1));
                    if (area == whArea && ((d == 5 && hour == 16) || (d == 4 && hour == 9))) {
                        temp = new BigDecimal(d == 5 ? "31.6" : "30.8");
                    }
                    rows.add(new StorageMonitorService.ImportRow(t.minusDays(d).atTime(hour, 0), temp, BigDecimal.valueOf(480 + d % 4 * 35, 1),
                            "TH-LOG-0" + (area == whArea ? 1 : 2) + "（示例）", null));
                }
            }
            as("qa1", () -> storageMonitor.importRows(area.id(), new StorageMonitorService.ImportReq(rows, false)));
        }

        // ---------- 运输条件和运输记录：精华液 5–30℃（示例）；第一批精华液从禾川到仓、京东那单顺丰发运都登记了，在范围内。
        // 天猫那单、后两批完工的精华液还没登记（出库、完工 3 天内登记，之后进总览待办） ----------
        as("qa1", () -> transport.createRequirement(new TransportService.ReqReq(serum.getId(), new BigDecimal("5"), new BigDecimal("30"), true,
                "避免阳光直射，防冻（示例，请按产品标签的贮存条件设定）", t.minusDays(30), null)));
        as("prod1", () -> transport.create(new TransportService.CreateReq(com.cosmetic.scm.domain.TransportDirection.INBOUND, List.of(done1.outputs().get(0).id()),
                com.cosmetic.scm.domain.TransportMode.VEHICLE, "禾川生物自有货车（示例）", null, t.minusDays(13).atTime(9, 0), t.minusDays(13).atTime(15, 30),
                true, new BigDecimal("16.5"), new BigDecimal("23.0"), "TH-CAR-01（示例）", false, null, null)));
        java.time.LocalDateTime shipJd = time.now().minusHours(2);
        java.time.LocalDateTime shipAt = shipJd.toLocalDate().isBefore(t) ? t.atStartOfDay() : shipJd;
        as("sales1", () -> transport.create(new TransportService.CreateReq(com.cosmetic.scm.domain.TransportDirection.OUTBOUND, List.of(soJd.id()),
                com.cosmetic.scm.domain.TransportMode.EXPRESS, "顺丰速运（示例）", "SF1000000001（示例）", shipAt, null,
                true, new BigDecimal("18.5"), new BigDecimal("24.0"), "顺丰温度标签（示例）", false, null, null)));

        // ---------- 在库成品定期检查：华东主仓今天查过一遍，都正常 ----------
        as("qa1", () -> stockCheckService.create(new com.cosmetic.scm.storage.StockCheckService.CreateReq(main.id(), t, "外观、包装密封、标签逐批看过（示例）",
                stockCheckService.batches(main.id()).stream().map(b -> new com.cosmetic.scm.storage.StockCheckService.LineReq(b.batchId(), false, null)).toList())));

        // ---------- 自产面霜：有工艺路线；已计划，待发料。发料后在生产单明细里填批生产记录 ----------
        for (String[] e : new String[][] {{"EQ-EM-01", "乳化锅 A（示例）", "2 号车间", "200"}, {"EQ-FL-01", "灌装机 1（示例）", "2 号车间", "120"}, {"EQ-SC-01", "电子秤 1（示例）", "称量间", "20"}}) {
            Long id = as("admin", () -> equipment.create(new EquipmentService.EquipmentReq(e[0], e[1], e[2], true, 12))).id();
            as("qa1", () -> equipment.calibrate(id, new EquipmentService.CalibrationReq(t.plusDays(Long.parseLong(e[3])).minusMonths(12),
                    com.cosmetic.scm.domain.CalibrationResult.PASS, "CAL-" + e[0], t.plusDays(Long.parseLong(e[3])), "示例校准记录")));
        }
        as("admin", () -> ownProduction.change(new com.cosmetic.scm.production.OwnProductionService.ChangeReq(true, "自有工厂做面霜（示例）", bootstrapAdminPassword), users.findByUsername("admin").orElseThrow()));
        for (String area : List.of("2 号车间", "3 号车间")) {
            as("admin", () -> workAreas.create(new com.cosmetic.scm.mes.WorkAreaService.AreaReq(area, "（示例）")));
        }
        var route = as("prod1", () -> routings.submit(cream.getId(), new RoutingService.SubmitReq(List.of(
                new RoutingService.StepReq("称量投料", "按配方逐项称量，双人核对物料和批号", true, null, null, null, null, false, true),
                new RoutingService.StepReq("乳化", "水相、油相分别升温后混合，均质 10 分钟", false, "乳化温度", new BigDecimal("70"), new BigDecimal("80"), "℃", true, true),
                new RoutingService.StepReq("冷却", "搅拌冷却后加入防腐体系", false, "料体 pH", new BigDecimal("5.0"), new BigDecimal("7.0"), null, false, true),
                new RoutingService.StepReq("灌装", "首件确认后连续灌装，每 30 分钟抽检装量", true, "装量", new BigDecimal("49"), new BigDecimal("52"), "g", true),
                new RoutingService.StepReq("包装贴标", "核对批号和限用日期后贴标装盒", false, null, null, null, null)), "首版（示例）")));
        as("qso1", () -> routings.decide(cream.getId(), route.get(0).id(), new RoutingService.DecideReq(true, null, DEMO_PASSWORD), qso));
        as("prod1", () -> production.create(new CreateMoReq(own.id(), cream.getId(), new BigDecimal("8000"), t.plusDays(7))));

        // ---------- 采购周期和起订量：登记了三种料和禾川的精华液；其他来源最近做过、买过但没登记，列表里会列出来 ----------
        term("purchase1", hc.id(), nia, 20, "5", "5", "整桶 5 kg（示例）");
        term("purchase1", hc.id(), gly, 7, null, "25", null);
        term("purchase1", mp.id(), btl, 25, "5000", "500", "整箱 500 个（示例）");
        term("prod1", a3.id(), serum, 20, "3000", "1000", "含排产和灌装（示例）");

        // ---------- 采购申请：拍摄和送样要用的彩盒，待采购批准 ----------
        as("prod1", () -> purchaseRequests.create(new com.cosmetic.scm.purchase.PurchaseRequestService.SaveReq(t.plusDays(14), "拍摄和送样用（示例）", null,
                List.of(new com.cosmetic.scm.purchase.PurchaseRequestService.LineReq(box2.getId(), new BigDecimal("500"), null)))));
    }

    private void term(String user, Long partnerId, Item item, int leadDays, String min, String multiple, String note) {
        as(user, () -> supplyTerms.save(partnerId, item.getId(), new com.cosmetic.scm.sourcing.SupplyTermService.TermReq(leadDays,
                min == null ? null : new BigDecimal(min), multiple == null ? null : new BigDecimal(multiple), note)));
    }

    // ---------- 小工具 ----------

    /** 示例单子都是今天补录的，生产日期在前面。 */
    private static final String DEMO_DATE_NOTE = "发料是后来补登的（示例）";

    private MoView reportAndComplete(Long id, CompleteReq req) {
        int oemRetainQty = 2;
        var materials = req.extMaterials().stream().map(m -> new OemPortalService.MaterialReq(
                m.itemId(), m.extBatchNo(), m.qty())).toList();
        as("oem1", () -> oemPortal.submitReport(id, new OemPortalService.ReportReq(req.actualQty(), req.mfgDate(),
                req.extBatchNo(), "QC-" + req.extBatchNo(), "王敏（示例）", req.balanceNote(),
                true, OEM_QSO, req.mfgDate(), materials, oemRetainQty, DEMO_DATE_NOTE, null)));
        return as("prod1", () -> production.complete(id, new CompleteReq(req.actualQty(), req.mfgDate(),
                req.extBatchNo(), req.warehouseId(), req.oemReleased(), req.balanceNote(), req.extMaterials(),
                req.actualQty().subtract(BigDecimal.valueOf(oemRetainQty)), "受托厂留样 " + oemRetainQty, null, DEMO_DATE_NOTE)));
    }

    private void user(String username, String name, Role... roles) {
        if (!users.existsByUsername(username)) {
            userService.newUser(username, name, DEMO_PASSWORD, EnumSet.copyOf(List.of(roles)));
        }
    }

    private Long sampleFile(String by, com.cosmetic.scm.domain.OwnerType type, Long id, String name) {
        return as(by, () -> attachments.upload(type, id, new DemoFile(name, "示例文件，不是真实资料。"), null)).id();
    }

    private <T> T as(String username, Supplier<T> action) {
        // 带上真实角色：附件等在服务层按岗位判断
        var roles = users.findByUsername(username).map(u -> u.getRoles().stream()
                .map(r -> new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + r.name())).toList()).orElse(List.of());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(username, null, roles));
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private long staff(String no, String name, String username, String post, boolean direct, LocalDate since) {
        return as("qa1", () -> staffService.create(new com.cosmetic.scm.staff.StaffService.StaffReq(no, name, username, null, post, direct, since, since))).id();
    }

    private void onboard(long staffId, String post, LocalDate on) {
        as("qa1", () -> trainingService.register(new com.cosmetic.scm.staff.TrainingService.SessionReq(null, com.cosmetic.scm.domain.TrainingKind.ONBOARD,
                com.cosmetic.scm.domain.TrainingCategory.SKILL, "岗位职责和操作规程（示例）", "岗位职责、相关制度和操作规程（示例）",
                com.cosmetic.scm.domain.TrainingMethod.PRACTICE, on, new BigDecimal("8"), "部门负责人（示例）", "现场提问和实操", post,
                List.of(new com.cosmetic.scm.staff.TrainingService.AttendeeReq(staffId, true, null)))));
    }

    private Item rm(String code, String name, String inci, BigDecimal limit, int shelf, String cost) {
        return master.createItem(new ItemReq(code, name, ItemType.RM, "kg", inci, limit, false, shelf, null, null, true,
                new BigDecimal(cost), null));
    }

    private Item pk(String code, String name, String cost) {
        return master.createItem(new ItemReq(code, name, ItemType.PK, "个", null, null, false, null, null, null, true,
                new BigDecimal(cost), null));
    }

    /** 成品不填标准成本，按 BOM 物料成本估算；只填指导价。 */
    private Item fg(String code, String name, String filing, String netG, String netLabel, String price) {
        return master.createItem(new ItemReq(code, name, ItemType.FG, "瓶", null, null, false, 36, filing, new BigDecimal(netG), true,
                null, new BigDecimal(price), null, netLabel));
    }

    private PartnerView partner(String code, String name, PartnerKind kind, String license, LocalDate expiry,
                                String scope, String prefix, String channel, int minShelf, boolean critical) {
        return master.createPartner(new PartnerReq(code, name, kind, license, expiry, scope, prefix, channel, minShelf,
                kind == PartnerKind.CUSTOMER ? "示例联系人 400-000-0000" : null, kind == PartnerKind.CUSTOMER ? "示例地址（上线前改为实际地址）" : null, true, critical));
    }

    private static PoLineReq line(Item item, String qty) {
        return new PoLineReq(item.getId(), new BigDecimal(qty));
    }

    /** 示例物料的生产企业，和包装标签上的一致。 */
    private static String maker(String itemCode) {
        return switch (itemCode) {
            case "RM-NIA-001" -> "示例精细化工";
            case "RM-HA-003" -> "示例生物科技";
            case "RM-GLY-002", "RM-SQU-005" -> "示例油脂化工";
            case "RM-PHE-004" -> "示例防腐剂厂";
            case "PK-BOX-002", "PK-BOX-004" -> "示例印务";
            default -> "明瓶包装（示例）";
        };
    }

    /** 登记一条关键原料，待签批。 */
    private com.cosmetic.scm.keymaterial.KeyMaterialService.EntryRef keyMaterial(Item item, String reason, String spec, String storageReq) {
        var e = as("qa1", () -> keyMaterials.register(item.getId(), new com.cosmetic.scm.keymaterial.KeyMaterialService.RegisterReq(reason, spec, storageReq,
                new BigDecimal("0.1"), "全项检验一次约用 50 g，留两次的量（示例）", 6)));
        return new com.cosmetic.scm.keymaterial.KeyMaterialService.EntryRef(item.getId(), e.id());
    }

    /** 登记一条合格物料供应商名录。 */
    private com.cosmetic.scm.approvedlist.ApprovedMaterialService.EntryRef listSource(PartnerView supplier, Item item, String qualityReq) {
        var e = as("purchase1", () -> approvedMaterials.register(supplier.id(), new com.cosmetic.scm.approvedlist.ApprovedMaterialService.RegisterReq(item.getId(),
                maker(item.getCode()), "示例地址（上线前改为实际地址）", qualityReq, "供应商现场审核合格，样品检验合格（示例）")));
        return new com.cosmetic.scm.approvedlist.ApprovedMaterialService.EntryRef(supplier.id(), e.id());
    }

    /** 来料验收每项都符合；示例原料都是国产的，进口检验检疫不适用。 */
    private static com.cosmetic.scm.purchase.ReceiptCheckService.CheckReq passed(String itemType) {
        return new com.cosmetic.scm.purchase.ReceiptCheckService.CheckReq("示例送货单",
                com.cosmetic.scm.domain.rules.ReceiptCheckRule.items(com.cosmetic.scm.domain.ItemType.valueOf(itemType)).stream()
                        .collect(java.util.stream.Collectors.toMap(i -> i, i -> i == com.cosmetic.scm.domain.ReceiptCheckItem.IMPORT
                                ? com.cosmetic.scm.domain.CheckResult.NA : com.cosmetic.scm.domain.CheckResult.OK)), null);
    }

    /** 下采购单并全部收货，返回生成的批号。expDate 为空时按保质期推算。 */
    private List<String> buyAndReceive(Long supplierId, Long whId, LocalDate mfg, LocalDate exp, PoLineReq... lines) {
        PoView po = as("purchase1", () -> purchase.create(new CreatePoReq(supplierId, List.of(lines))));
        List<ReceiveLineReq> recv = po.lines().stream()
                .map(l -> new ReceiveLineReq(l.id(), l.qty(), "EXT-" + l.itemCode() + "-" + mfg.toString().replace("-", ""),
                        mfg, exp, whId, maker(l.itemCode()), passed(l.itemType())))
                .toList();
        return as("purchase1", () -> purchase.receive(po.id(), new ReceiveReq(recv)));
    }
}
