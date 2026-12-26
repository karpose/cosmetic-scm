package com.cosmetic.scm.golive;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.FormulaStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.master.WarehouseRepository;
import com.cosmetic.scm.mes.EquipmentRepository;
import com.cosmetic.scm.mes.RoutingVersionRepository;
import com.cosmetic.scm.plm.ComplianceService;
import com.cosmetic.scm.plm.FormulaVersionRepository;
import com.cosmetic.scm.plm.AnnualReportChecks;
import com.cosmetic.scm.plm.ProductFilingRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.UserRepository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 上线前检查（SOP-09）：把“还缺什么才能用”直接查出来。很多缺口要到用的时候才暴露：
 * 没有质量安全负责人账号，系统就没人能上市放行；没有退货隔离区，退货就登记不了。
 * 只读，每次打开实时计算。BLOCK 不处理主线走不通；WARN 建议处理；OK 没问题。
 */
@Service
@RequiredArgsConstructor
public class GoLiveService {

    private static final int SAMPLE = 5;

    private final UserRepository users;
    private final WarehouseRepository warehouses;
    private final ItemRepository items;
    private final PartnerRepository partners;
    private final com.cosmetic.scm.qms.SupplierAuditRepository supplierAudits;
    private final FormulaVersionRepository formulas;
    private final ProductFilingRepository filings;
    private final com.cosmetic.scm.plm.FilingFactoryRepository filingFactories;
    private final RoutingVersionRepository routings;
    private final com.cosmetic.scm.production.OwnProductionRepository ownProduction;
    private final EquipmentRepository equipment;
    private final BatchRepository batches;
    private final TimeProvider time;
    private final com.cosmetic.scm.master.RegulatoryService regulatory;
    private final com.cosmetic.scm.plm.RawMaterialUsage rawMaterialUsage;
    private final com.cosmetic.scm.approvedlist.ApprovedMaterialRepository approvedMaterials;
    private final com.cosmetic.scm.supplierfile.SupplierFiles supplierFiles;
    private final com.cosmetic.scm.keymaterial.KeyMaterialRepository keyMaterials;
    private final com.cosmetic.scm.plm.ProductEvidence productEvidence;
    private final com.cosmetic.scm.plm.ProductStandards productStandards;
    private final ComplianceService complianceDocs;
    private final com.cosmetic.scm.plm.StabilityService stability;
    private final com.cosmetic.scm.quality.QualitySpecService qualitySpecs;
    private final com.cosmetic.scm.quality.FactoryTests factoryTests;
    private final com.cosmetic.scm.qms.GmpSelfCheckRepository selfChecks;
    private final com.cosmetic.scm.qms.QsoAppointmentRepository qsoAppointments;
    private final com.cosmetic.scm.oemcontract.OemContractRepository oemContracts;
    private final com.cosmetic.scm.oemcontract.OemContractProductRepository oemContractProducts;
    private final com.cosmetic.scm.plm.DocControlService docControl;
    private final com.cosmetic.scm.qms.LegalRepRepository legalReps;
    private final com.cosmetic.scm.qms.OrgDepartmentRepository departments;
    private final com.cosmetic.scm.complaint.VigilanceStaffRepository vigilanceStaff;
    private final com.cosmetic.scm.staff.StaffMemberRepository staff;

    @Value("${scm.demo-data:false}")
    private boolean demoData;
    @Value("${scm.notify.mail-to:}")
    private String mailTo;
    @Value("${scm.notify.wecom-webhook:}")
    private String wecom;

    /** state: OK / WARN / BLOCK */
    public record Check(String group, String title, String state, String detail, String route) {
    }

    public record Checklist(List<Check> checks, long blocking, long warnings) {
    }

    @Transactional(readOnly = true)
    public Checklist checklist() {
        List<Check> c = new ArrayList<>();
        accounts(c);
        masterData(c);
        formulas(c);
        compliance(c);
        production(c);
        stockAndOthers(c);
        return new Checklist(c, c.stream().filter(x -> "BLOCK".equals(x.state())).count(),
                c.stream().filter(x -> "WARN".equals(x.state())).count());
    }

    private void accounts(List<Check> c) {
        String g = "账号";
        c.add(demoData
                ? new Check(g, "示例数据", "BLOCK", "示例数据和示例账号（密码公开）还开着，正式上线前把 SCM_DEMO_DATA 设为 false，并用空库部署", null)
                : new Check(g, "示例数据", "OK", "已关闭", null));
        List<AppUser> active = users.findAll().stream().filter(AppUser::isEnabled).toList();
        c.add(roleCheck(active, Role.QSO, "质量安全负责人账号", "没有的话，成品无法上市放行、配方变更无法生效、期初库存无法导入"));
        c.add(roleCheck(active, Role.QA, "质量检验账号", "没有的话，物料无法检验放行"));
        c.add(roleCheck(active, Role.WAREHOUSE, "仓库账号", "没有的话，要由其它岗位代为操作收发货"));
        long noEmail = active.stream().filter(u -> !u.isPortal() && u.getEmail() == null).count();
        c.add(noEmail > 0 && mailTo.isBlank() && wecom.isBlank()
                ? new Check(g, "每日提醒", "WARN", "还没有配置邮件或企业微信，到期事项只能在总览里看到", "/notifications")
                : new Check(g, "每日提醒", "OK", wecom.isBlank() && mailTo.isBlank() ? "账号已填邮箱" : "已配置", "/notifications"));
    }

    private Check roleCheck(List<AppUser> active, Role role, String title, String why) {
        long n = active.stream().filter(u -> u.hasRole(role)).count();
        boolean blocking = role != Role.WAREHOUSE;
        return n > 0 ? new Check("账号", title, "OK", n + " 个", "/users")
                : new Check("账号", title, blocking ? "BLOCK" : "WARN", why, "/users");
    }

    private void masterData(List<Check> c) {
        String g = "主数据";
        LocalDate today = time.today();
        c.add(warehouses.findByKind(WarehouseKind.OWN).isEmpty()
                ? new Check(g, "自有仓", "BLOCK", "至少要有一个自有仓才能收货和发料", "/master")
                : new Check(g, "自有仓", "OK", warehouses.findByKind(WarehouseKind.OWN).size() + " 个", "/master"));
        c.add(warehouses.findByKind(WarehouseKind.RETURN).isEmpty()
                ? new Check(g, "退货隔离区", "BLOCK", "没有的话，销售退货登记不了。新增一个类型为“退货隔离区”的仓库", "/master")
                : new Check(g, "退货隔离区", "OK", "已建", "/master"));
        List<Item> allItems = items.findAll().stream().filter(Item::isActive).toList();
        List<Item> fg = allItems.stream().filter(i -> i.getItemType() == ItemType.FG).toList();
        c.add(allItems.isEmpty() ? new Check(g, "物料和成品", "BLOCK", "还没有导入物料", "/master")
                : new Check(g, "物料和成品", fg.isEmpty() ? "BLOCK" : "OK", "物料 " + (allItems.size() - fg.size()) + " 个，成品 " + fg.size() + " 个", "/master"));
        List<Item> noCost = allItems.stream().filter(i -> i.getItemType() != ItemType.FG && i.getItemType() != ItemType.SF && i.getStdCost() == null).toList();
        boolean noMaterials = allItems.stream().allMatch(i -> i.getItemType() == ItemType.FG || i.getItemType() == ItemType.SF);
        // 一个都没有时不能写“都已填写”，看着像已经检查通过了
        c.add(noCost.isEmpty() ? new Check(g, "标准成本", "OK", noMaterials ? "还没有物料，导入后再检查" : "物料都已填写", "/master")
                : new Check(g, "标准成本", "WARN", noCost.size() + " 个物料没填，看板金额会偏低：" + codes(noCost), "/master"));

        List<Partner> all = partners.findAll();
        for (PartnerKind kind : List.of(PartnerKind.SUPPLIER, PartnerKind.CUSTOMER)) {
            String title = kind.getLabel();
            long n = all.stream().filter(p -> p.getKind() == kind).count();
            c.add(n == 0 ? new Check(g, title, "BLOCK", "还没有导入" + title, "/master") : new Check(g, title, "OK", n + " 家", "/master"));
        }
        boolean ownOn = ownProduction.current().isEnabled();
        List<Partner> factories = all.stream().filter(p -> p.getKind() == PartnerKind.OEM || ownOn && p.getKind() == PartnerKind.OWN_FACTORY).toList();
        c.add(factories.isEmpty() ? new Check(g, "生产方", "BLOCK", ownOn ? "至少要有一个受托厂或自有工厂才能下生产单" : "至少要有一个受托厂才能下委托单（自己生产的，请管理员在“生产与委托”页打开自有生产）", "/master")
                : new Check(g, "生产方", "OK", factories.size() + " 家", "/master"));
        List<Partner> bad = all.stream().filter(p -> p.getKind() != PartnerKind.CUSTOMER && !p.usable(today)).toList();
        boolean noVendors = all.stream().allMatch(p -> p.getKind() == PartnerKind.CUSTOMER);
        c.add(bad.isEmpty() ? new Check(g, "供应商和受托厂资质", "OK", noVendors ? "还没有供应商和受托厂，导入后再检查" : "都在合格名录内且未过期", "/qms?tab=audits")
                : new Check(g, "供应商和受托厂资质", "WARN", bad.size() + " 家不能下单（不在名录或资质过期）：" + names(bad)
                        + "。名录由质量部在供应商审核里登记", "/qms?tab=audits"));
        // 2026-12-24 以前主数据里能直接勾选名录，升级后还在名录内但没有审核记录的要补
        java.util.Set<Long> audited = supplierAudits.findAuditedPartnerIds();
        List<Partner> neverAudited = all.stream().filter(p -> p.getKind().audited() && p.isQualified() && !audited.contains(p.getId())).toList();
        c.add(neverAudited.isEmpty() ? new Check(g, "供应商审核记录", "OK", noVendors ? "还没有供应商和受托厂，导入后再检查" : "名录内的都有审核记录", "/qms?tab=audits")
                : new Check(g, "供应商审核记录", "WARN", neverAudited.size() + " 家在合格名录内但没有审核记录：" + names(neverAudited), "/qms?tab=audits"));
        // 名录要写到物料、质量要求和生产企业（检查要点）；只看品牌供料，工厂代采的由受托厂管
        List<String> unlisted = approvedMaterials.bomMaterialsNotListed(com.cosmetic.scm.domain.SupplyMode.BRAND, com.cosmetic.scm.domain.ApprovedMaterialStatus.APPROVED);
        c.add(unlisted.isEmpty() ? new Check(g, "合格物料供应商名录", "OK", "配方里由品牌供料的物料都有签批过的供应商和生产企业", "/qms?tab=approved")
                : new Check(g, "合格物料供应商名录", "WARN", unlisted.size() + " 种品牌供料的物料没有列入名录（供应商、质量要求、生产企业），可以批量导入："
                        + String.join("、", unlisted.stream().limit(5).toList()) + (unlisted.size() > 5 ? " 等" : ""), "/qms?tab=approved"));
        // GMP 第二十八条第一款：和物料供应商签采购合同，写明物料验收标准和双方质量责任
        List<Partner> suppliers = all.stream().filter(p -> p.getKind() == PartnerKind.SUPPLIER && p.isQualified()).toList();
        java.util.Map<Long, String> gaps = supplierFiles.contractGaps(suppliers.stream().map(Partner::getId).toList());
        c.add(gaps.isEmpty() ? new Check(g, "供应商采购合同", "OK", suppliers.isEmpty() ? "还没有合格供应商，审核后再检查" : "合格供应商都有签批过的有效采购合同", "/supplier-files")
                : new Check(g, "供应商采购合同", "WARN", gaps.size() + " 家合格供应商没有签批过的有效采购合同，或没写明物料验收标准、双方质量责任："
                        + names(suppliers.stream().filter(p -> gaps.containsKey(p.getId())).toList()), "/supplier-files"));
        // GMP 第三十条第二款：建立关键原料目录并留样。哪些是关键原料由质量部定
        long supplied = keyMaterials.countSuppliedMaterials(com.cosmetic.scm.domain.SupplyMode.BRAND, ItemType.RM);
        int listed = keyMaterials.findByStatusOrderById(com.cosmetic.scm.domain.KeyMaterialStatus.APPROVED).size();
        c.add(supplied == 0 || listed > 0 ? new Check(g, "关键原料目录", "OK", listed > 0 ? "目录内 " + listed + " 种关键原料" : "生效配方里还没有品牌供料的原料", "/qms?tab=keyMaterials")
                : new Check(g, "关键原料目录", "WARN", "生效配方里有 " + supplied + " 种品牌供料的原料，还没有登记哪些是关键原料", "/qms?tab=keyMaterials"));
        List<Partner> noContact = all.stream().filter(p -> p.getKind() == PartnerKind.CUSTOMER && (p.getContact() == null || p.getAddress() == null)).toList();
        boolean noCustomers = all.stream().noneMatch(p -> p.getKind() == PartnerKind.CUSTOMER);
        c.add(noContact.isEmpty() ? new Check(g, "客户联系方式", "OK", noCustomers ? "还没有客户，导入后再检查" : "都已填写", "/master")
                : new Check(g, "客户联系方式", "WARN", noContact.size() + " 家缺联系方式或地址，销售记录和召回要用：" + names(noContact), "/master"));
    }

    private void formulas(List<Check> c) {
        String g = "配方与备案";
        List<Item> fg = items.findAll().stream().filter(i -> i.isActive() && i.getItemType() == ItemType.FG).toList();
        List<Item> noFormula = fg.stream().filter(i -> formulas.findFirstByFgItemIdAndStatus(i.getId(), FormulaStatus.EFFECTIVE).isEmpty()).toList();
        List<Item> unsigned = noFormula.stream()
                .filter(i -> formulas.existsByFgItemIdAndStatusIn(i.getId(), List.of(FormulaStatus.DRAFT, FormulaStatus.PENDING))).toList();
        List<Item> missing = noFormula.stream().filter(i -> !unsigned.contains(i)).toList();
        c.add(noFormula.isEmpty() ? new Check(g, "成品配方", "OK", fg.isEmpty() ? "还没有成品，导入后再检查" : "都已录入并签批", "/master")
                : new Check(g, "成品配方", "BLOCK", String.join("；", java.util.stream.Stream.of(
                        missing.isEmpty() ? null : missing.size() + " 个成品没有配方：" + codes(missing),
                        unsigned.isEmpty() ? null : unsigned.size() + " 个成品的首版配方还没有签批：" + codes(unsigned))
                        .filter(java.util.Objects::nonNull).toList()) + "。签批生效后才能下生产单", missing.isEmpty() ? "/formulas" : "/master"));
        List<Item> noFiling = fg.stream().filter(i -> i.getFilingNo() == null).toList();
        c.add(noFiling.isEmpty() ? new Check(g, "备案编号", "OK", fg.isEmpty() ? "还没有成品，导入后再检查" : "都已登记", "/formulas?tab=filings")
                : new Check(g, "备案编号", "BLOCK", noFiling.size() + " 个成品没有备案编号，不能上市放行：" + codes(noFiling), "/formulas?tab=filings"));
        List<Item> noNet = fg.stream().filter(i -> i.getNetG() == null && (i.getNetLabel() == null || i.getNetLabel().isBlank())).toList();
        c.add(noNet.isEmpty() ? new Check(g, "净含量", "OK", fg.isEmpty() ? "还没有成品，导入后再检查" : "都已填写", "/master")
                : new Check(g, "净含量", "WARN", noNet.size() + " 个成品没填净含量，销售记录要写：" + codes(noNet), "/master"));
        java.util.Set<Long> otherSpecs = items.findByMainItemIdIsNotNull().stream().map(Item::getId).collect(java.util.stream.Collectors.toSet());
        long unchecked = filings.findByStatus(FilingStatus.FILED).stream().filter(f -> !otherSpecs.contains(f.getFgItemId()) && AnnualReportChecks.needsDate(f, time.today().getYear())).count();
        c.add(unchecked == 0 ? new Check(g, "备案记录", "OK", fg.isEmpty() ? "还没有成品，导入后再检查" : "类型和备案时间都能确定", "/formulas?tab=filings")
                : new Check(g, "备案记录", "WARN", unchecked + " 条是自动生成的，从备案编号判断不了类型或满没满一年，请补登类型和日期；特殊化妆品要补注册证有效期，否则到期提醒不生效", "/formulas?tab=filings"));
        var registrations = com.cosmetic.scm.plm.ProductRegistrations.of(filings, fg.stream().map(Item::getId).toList(), time.today());
        var listed = com.cosmetic.scm.plm.FilingFactories.load(filingFactories, registrations.values().stream().map(com.cosmetic.scm.plm.ProductRegistrations.Status::filingId).toList());
        List<Item> noFactory = fg.stream().filter(i -> registrations.get(i.getId()).filingId() != null && !listed.containsKey(registrations.get(i.getId()).filingId())).toList();
        c.add(noFactory.isEmpty() ? new Check(g, "备案的生产企业", "OK", fg.isEmpty() ? "还没有成品，导入后再检查" : "现行的注册备案都登记了生产企业", "/formulas?tab=filings")
                : new Check(g, "备案的生产企业", "WARN", noFactory.size() + " 个成品现行的注册备案没有登记生产企业，下单和放行时核对不了，请照备案凭证补登：" + codes(noFactory), "/formulas?tab=filings"));
    }

    private void compliance(List<Check> c) {
        String g = "合规资料";
        long rules = regulatory.inForceCount();
        c.add(rules == 0 ? new Check(g, "法规目录", "WARN", "还没有导入。现在禁用和限用只靠物料上人工标的，请按官方发布的版本导入", "/compliance?tab=regulatory")
                : new Check(g, "法规目录", "OK", rules + " 条。法规更新时要重新导入", "/compliance?tab=regulatory"));
        long violations = regulatory.violations().size();
        if (violations > 0) {
            c.add(new Check(g, "配方和法规", "BLOCK", violations + " 处生效配方不符合法规目录", "/compliance?tab=regulatory"));
        }
        for (var u : regulatory.upcoming()) {
            long products = u.issues().stream().map(com.cosmetic.scm.master.RegulatoryService.UpcomingIssue::fgItemId).distinct().count();
            if (products > 0) {
                c.add(new Check(g, "即将施行的法规", "WARN", u.effectiveFrom() + " 起有 " + products + " 个成品的配方会不符合，请在施行前调整并办变更", "/compliance?tab=regulatory"));
            }
        }
        List<String> noProfile = rawMaterialUsage.missing();
        c.add(noProfile.isEmpty() ? new Check(g, "原料资料", "OK", "在用原料都有签批过的生产商、组成和安全信息", "/compliance?tab=materials")
                : new Check(g, "原料资料", "WARN", noProfile.size() + " 种在用原料没有签批过的资料，复配原料里的限用物质查不出来", "/compliance?tab=materials"));
        List<ComplianceService.ProductStatus> products = complianceDocs.statuses().stream().filter(p -> p.versionId() != null).toList();
        long incomplete = products.stream().filter(p -> !p.complete()).count();
        c.add(incomplete == 0 ? new Check(g, "产品合规资料", "OK", products.isEmpty() ? "还没有配方，导入后再检查" : "安全评估和标签都已签批", "/compliance")
                : new Check(g, "产品合规资料", "WARN", incomplete + " 个成品缺已签批的安全评估或标签", "/compliance"));
        long noEvidence = productEvidence.all().stream().filter(r -> r.gaps() > 0).count();
        c.add(noEvidence == 0 ? new Check(g, "检验报告和功效依据", "OK", products.isEmpty() ? "还没有配方，导入后再检查" : "都已登记并签批", "/compliance?tab=evidence")
                : new Check(g, "检验报告和功效依据", "WARN", noEvidence + " 个成品缺已签批的检验报告、功效宣称评价，或还没登记宣称", "/compliance?tab=evidence"));
        long noStandard = productStandards.all().stream().filter(r -> !r.ok()).count();
        c.add(noStandard == 0 ? new Check(g, "产品执行的标准", "OK", products.isEmpty() ? "还没有配方，导入后再检查" : "都已签批，和备案、配方、质量标准对得上", "/formulas?tab=standards")
                : new Check(g, "产品执行的标准", "WARN", noStandard + " 个产品没有已签批的执行标准，或者和备案、配方、质量标准对不上", "/formulas?tab=standards"));
        java.util.Set<Long> withSpec = qualitySpecs.itemsWithSpec();
        c.add(withSpec.isEmpty() ? new Check(g, "质量标准", "WARN", "还没有生效的质量标准，现在放行只看检验报告编号。录入标准后，有标准的物料放行前要逐项录检验结果", "/specs")
                : new Check(g, "质量标准", "OK", withSpec.size() + " 个物料有生效标准，放行前要逐项录检验结果；其余按检验报告编号放行", "/specs"));
        // 检查要点委托生产版第 13 项：成品检验项目至少包括出厂检验项目
        var factory = factoryTests.overview();
        long unmarked = factory.noSpec() + factory.notMarked();
        c.add(unmarked == 0 ? new Check(g, "成品出厂检验项目", "OK", factory.total() == 0 ? "还没有启用的成品，导入后再检查" : factory.total() + " 个成品都标出了出厂检验项目", "/specs?tab=factory")
                : new Check(g, "成品出厂检验项目", "WARN", factory.noSpec() + " 个成品没有生效的质量标准，" + factory.notMarked() + " 个的标准没有标出出厂检验项目", "/specs?tab=factory"));
        List<com.cosmetic.scm.plm.StabilityService.ProductCoverage> coverage = stability.coverage();
        long noBasis = coverage.stream().filter(p -> !"OK".equals(p.state())).count();
        c.add(noBasis == 0 ? new Check(g, "稳定性依据", "OK", coverage.isEmpty() ? "还没有配方，导入后再检查" : "保质期都有已签批的结论", "/stability?tab=products")
                : new Check(g, "稳定性依据", "WARN", noBasis + " 个成品的保质期没有足够的稳定性结论（已有报告的可以按实际开始日期补录）", "/stability?tab=products"));
        // 质量安全负责人任职档案（检查要点委托生产版第 4 项）
        var qsoNow = qsoAppointments.findFirstByStatus(com.cosmetic.scm.domain.AppointmentStatus.ACTIVE);
        c.add(qsoNow.isPresent() ? new Check(g, "质量安全负责人任职", "OK", qsoNow.get().getPersonName() + "，" + qsoNow.get().getAppointedOn() + " 任职", "/qso")
                : new Check(g, "质量安全负责人任职", "WARN", "还没有登记生效的质量安全负责人任职档案（专业、经验、任命文件）", "/qso"));
        organization(c, g);
        // 检查要点要求建立的制度：可选的（提供物料时才要）不算缺
        List<com.cosmetic.scm.plm.ProcedureCoverage.Row> procs = docControl.procedureCoverage();
        List<String> missing = procs.stream().filter(r -> !r.optional() && r.state() != com.cosmetic.scm.plm.ProcedureCoverage.State.ESTABLISHED).map(r -> r.label()).toList();
        c.add(missing.isEmpty() ? new Check(g, "必备制度", "OK", "检查要点要求的制度都有生效的受控文件", "/docs?tab=procedures")
                : new Check(g, "必备制度", "WARN", missing.size() + " 项制度还没有生效的受控文件：" + String.join("、", missing.subList(0, Math.min(6, missing.size())))
                        + (missing.size() > 6 ? " 等" : ""), "/docs?tab=procedures"));
        // 每年要按检查要点（委托生产版）自查一次；上线前不拦，只提示
        var lastCheck = selfChecks.findFirstByStatusOrderByApprovedAtDesc(com.cosmetic.scm.domain.SelfCheckStatus.APPROVED);
        boolean recent = lastCheck.isPresent() && lastCheck.get().getApprovedAt().toLocalDate().plusMonths(12).isAfter(time.today());
        c.add(recent ? new Check(g, "年度 GMP 自查", "OK", "最近一次 " + lastCheck.get().getCheckNo() + " 于 " + lastCheck.get().getApprovedAt().toLocalDate() + " 签批，结论："
                        + lastCheck.get().getConclusion().getLabel(), "/self-checks")
                : new Check(g, "年度 GMP 自查", "WARN", lastCheck.isEmpty() ? "还没有按检查要点（委托生产版）做过自查，上线后一年内要做一次"
                        : "最近一次自查已超过 12 个月", "/self-checks"));
    }

    /** 法定代表人、部门、投诉和监测人员、从业人员档案：平时用不到，真出了严重不良反应或迎检时才发现没登记，流程走不下去。 */
    private void organization(List<Check> c, String g) {
        boolean rep = legalReps.findFirstByStatus(com.cosmetic.scm.domain.AppointmentStatus.ACTIVE).isPresent();
        c.add(rep ? new Check(g, "法定代表人", "OK", "已登记", "/org")
                : new Check(g, "法定代表人", "WARN", "还没有登记。有因启动自查、质量安全负责人报告和年度自查都要向法定代表人报告，没有登记走不完", "/org"));
        var active = departments.findByActiveTrueOrderByNameAsc();
        var covered = active.stream().flatMap(d -> com.cosmetic.scm.qms.OrgService.parseFunctions(d.getFunctions()).stream()).collect(Collectors.toSet());
        String uncovered = java.util.Arrays.stream(com.cosmetic.scm.domain.OrgFunction.values()).filter(f -> f.isRequired() && !covered.contains(f))
                .map(com.cosmetic.scm.domain.OrgFunction::getLabel).collect(Collectors.joining("、"));
        c.add(uncovered.isEmpty() ? new Check(g, "部门和职责", "OK", active.size() + " 个部门，关键环节都有负责部门", "/org")
                : new Check(g, "部门和职责", "WARN", "还没有负责部门的关键环节：" + uncovered, "/org"));
        var duties = vigilanceStaff.findByEndedOnIsNullOrderById().stream().map(com.cosmetic.scm.complaint.VigilanceStaff::getDuty).collect(Collectors.toSet());
        String noDuty = java.util.Arrays.stream(com.cosmetic.scm.domain.VigilanceDuty.values()).filter(d -> !duties.contains(d))
                .map(com.cosmetic.scm.domain.VigilanceDuty::getLabel).collect(Collectors.joining("、"));
        c.add(noDuty.isEmpty() ? new Check(g, "投诉和不良反应人员", "OK", "投诉处理、不良反应监测都已指定人员", "/quality-events?tab=staff")
                : new Check(g, "投诉和不良反应人员", "WARN", "还没有指定" + noDuty + "人员，投诉分派不下去", "/quality-events?tab=staff"));
        c.add(staff.count() > 0 ? new Check(g, "从业人员档案", "OK", "已登记", "/staff")
                : new Check(g, "从业人员档案", "WARN", "还没有登记，健康检查和上岗培训核对不了", "/staff"));
    }

    private void production(List<Check> c) {
        String g = "生产";
        List<Partner> allPartners = partners.findAll();
        boolean ownOn = ownProduction.current().isEnabled();
        boolean ownFactory = ownOn && allPartners.stream().anyMatch(p -> p.getKind() == PartnerKind.OWN_FACTORY);
        c.add(new Check(g, "自有生产", ownOn && !ownFactory ? "WARN" : "OK", !ownOn ? "没有打开，只做委托生产"
                : ownFactory ? "已打开" : "已打开，但还没有登记自有工厂；只做委托生产的请关闭", "/production?tab=orders"));
        // 委托生产合同（检查要点委托生产版第 8 项）：合格名录里的受托厂都要有执行中的合同
        List<Partner> oems = allPartners.stream().filter(p -> p.getKind() == PartnerKind.OEM && p.isQualified()).toList();
        if (!oems.isEmpty()) {
            LocalDate today = time.today();
            var terms = com.cosmetic.scm.oemcontract.OemContractTerms.ofFactories(oemContracts, oemContractProducts, oems.stream().map(Partner::getId).toList());
            List<Partner> noContract = oems.stream().filter(p -> terms.stream().noneMatch(t -> t.factoryId().equals(p.getId()) && t.inForce(today))).toList();
            c.add(noContract.isEmpty() ? new Check(g, "委托生产合同", "OK", oems.size() + " 家受托厂都有执行中的合同", "/oem-contracts")
                    : new Check(g, "委托生产合同", "WARN", noContract.size() + " 家受托厂还没有执行中的委托生产合同（签批后下委托单才有依据）：" + names(noContract), "/oem-contracts"));
        }
        if (ownFactory) {
            java.util.Set<Long> routed = java.util.Set.copyOf(routings.effectiveItemIds());
            List<Item> noRouting = items.findAll().stream().filter(i -> i.isActive() && i.getItemType() == ItemType.FG && !routed.contains(i.getId())).toList();
            c.add(noRouting.isEmpty() ? new Check(g, "工艺路线", "OK", "成品都有签批过的工艺路线", "/formulas?tab=routing")
                    : new Check(g, "工艺路线", "WARN", noRouting.size() + " 个成品没有签批过的工艺路线，自产时不能发料（全部委托生产的可忽略）：" + codes(noRouting), "/formulas?tab=routing"));
        }
        long total = equipment.count();
        long overdue = equipment.findAll().stream().filter(e -> e.isNeedsCalibration() && (e.getNextDue() == null || e.getNextDue().isBefore(time.today()))).count();
        c.add(total == 0 ? new Check(g, "设备台账", ownFactory ? "WARN" : "OK", ownFactory ? "还没有维护设备，工序无法要求记录设备" : "没有自有生产，可以不维护", "/qms?tab=equipment")
                : overdue > 0 ? new Check(g, "设备台账", "WARN", overdue + " 台校准已过期或没有校准记录，不能用于批记录", "/qms?tab=equipment")
                : new Check(g, "设备台账", "OK", total + " 台，校准都有效", "/qms?tab=equipment"));
    }

    private void stockAndOthers(List<Check> c) {
        long opening = batches.countBySourceType(SourceType.OPEN);
        c.add(opening > 0 ? new Check("库存", "期初库存", "OK", "已导入 " + opening + " 个批次", "/inventory-ops")
                : new Check("库存", "期初库存", "WARN", "还没有导入。仓库里有现货的话，按盘点表在“库存作业”导入，不要用虚构单据录入", "/inventory-ops"));
    }

    private static String codes(List<Item> list) {
        String s = list.stream().limit(SAMPLE).map(Item::getCode).collect(Collectors.joining("、"));
        return list.size() > SAMPLE ? s + " 等" : s;
    }

    private static String names(List<Partner> list) {
        String s = list.stream().limit(SAMPLE).map(Partner::getName).collect(Collectors.joining("、"));
        return list.size() > SAMPLE ? s + " 等" : s;
    }
}
