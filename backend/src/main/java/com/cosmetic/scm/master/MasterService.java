package com.cosmetic.scm.master;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.FieldDiff;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.FilingType;
import com.cosmetic.scm.domain.FormulaStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.rules.FormulaCompliance;
import com.cosmetic.scm.domain.rules.SpecFormula;
import com.cosmetic.scm.master.MasterDtos.BomLineReq;
import com.cosmetic.scm.master.MasterDtos.BomLineView;
import com.cosmetic.scm.master.MasterDtos.BomReq;
import com.cosmetic.scm.master.MasterDtos.BomView;
import com.cosmetic.scm.master.MasterDtos.ItemReq;
import com.cosmetic.scm.master.MasterDtos.PartnerReq;
import com.cosmetic.scm.master.MasterDtos.PartnerView;
import com.cosmetic.scm.master.MasterDtos.WarehouseReq;
import com.cosmetic.scm.master.MasterDtos.WarehouseView;
import com.cosmetic.scm.master.RegulatoryService.MaterialLine;
import com.cosmetic.scm.plm.FormulaLine;
import com.cosmetic.scm.plm.FormulaLineRepository;
import com.cosmetic.scm.plm.FormulaVersion;
import com.cosmetic.scm.plm.FormulaVersionRepository;
import com.cosmetic.scm.plm.ProductFiling;
import com.cosmetic.scm.plm.ProductFilingRepository;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class MasterService {

    /** 资质到期前多少天开始提醒。 */
    public static final int LICENSE_WARN_DAYS = 60;

    private final ItemRepository items;
    private final PartnerRepository partners;
    private final WarehouseRepository warehouses;
    private final BomRepository boms;
    private final BomLineRepository bomLines;
    private final FormulaVersionRepository formulaVersions;
    private final RegulatoryService regulatory;
    private final FormulaLineRepository formulaLines;
    private final ProductFilingRepository filings;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;
    private final com.cosmetic.scm.production.MfgOrderRepository orders;
    private final com.cosmetic.scm.inventory.StockRepository stocks;

    public record MasterSummary(
            int totalItems, int activeItems, int activeRm, int activePk, int activeFg, int bannedRm,
            int totalPartners, int suppliersCount, int factoriesCount, int customersCount,
            int licenseExpiredCount, int licenseExpiringCount, int unqualifiedNonCustomerCount,
            int warehousesCount, int bomsConfiguredCount) {
    }

    @Transactional(readOnly = true)
    public MasterSummary summary() {
        LocalDate today = time.today();
        List<Item> allItems = items.findAll();
        var rules = regulatory.materialRules(allItems);
        int activeItems = 0, activeRm = 0, activePk = 0, activeFg = 0, bannedRm = 0;
        for (Item i : allItems) {
            if (i.isActive()) {
                activeItems++;
                if (i.getItemType() == ItemType.RM) {
                    activeRm++;
                } else if (i.getItemType() == ItemType.PK) {
                    activePk++;
                } else if (i.getItemType() == ItemType.FG) {
                    activeFg++;
                }
            }
            if (i.getItemType() == ItemType.RM && rules.get(i.getId()).banned()) {
                bannedRm++;
            }
        }
        List<Partner> allPartners = partners.findAll();
        int suppliersCount = 0, factoriesCount = 0, customersCount = 0;
        int licenseExpired = 0, licenseExpiring = 0, unqualifiedNonCustomer = 0;
        for (Partner p : allPartners) {
            if (p.getKind() == PartnerKind.SUPPLIER) {
                suppliersCount++;
            } else if (p.getKind() == PartnerKind.OEM || p.getKind() == PartnerKind.OWN_FACTORY) {
                factoriesCount++;
            } else if (p.getKind() == PartnerKind.CUSTOMER) {
                customersCount++;
            }
            if (p.getKind() != PartnerKind.CUSTOMER && !p.isQualified()) {
                unqualifiedNonCustomer++;
            }
            if (p.getLicenseExpiry() != null) {
                long daysLeft = ChronoUnit.DAYS.between(today, p.getLicenseExpiry());
                if (daysLeft < 0) {
                    licenseExpired++;
                } else if (daysLeft <= LICENSE_WARN_DAYS) {
                    licenseExpiring++;
                }
            }
        }
        return new MasterSummary(
                allItems.size(), activeItems, activeRm, activePk, activeFg, bannedRm,
                allPartners.size(), suppliersCount, factoriesCount, customersCount,
                licenseExpired, licenseExpiring, unqualifiedNonCustomer,
                (int) warehouses.count(), (int) boms.count());
    }

    // ---------- 物料 ----------

    @Transactional(readOnly = true)
    public List<Item> listItems() {
        return items.findAll().stream()
                .sorted(Comparator.comparing((Item i) -> i.getItemType().ordinal()).thenComparing(Item::getCode))
                .toList();
    }

    @Transactional
    public Item createItem(ItemReq req) {
        if (items.existsByCode(req.code())) {
            throw new BizException("物料编码 " + req.code() + " 已存在");
        }
        Item item = new Item();
        item.setCode(req.code().trim());
        if (req.itemType() == ItemType.SF) {
            item.setBulkOfItemId(req.bulkOfItemId());
            requireBulk(item, req);
        }
        applyItem(item, req);
        items.save(item);
        recordFilingFromMaster(item);
        audit.log("新增物料", item.getCode(), item.getName() + "（" + item.getItemType().getLabel() + "）");
        return item;
    }

    @Transactional
    public Item updateItem(Long id, ItemReq req) {
        // 成品先锁行：净含量、保质期要和同一产品的其他规格对得上，和关联规格互斥
        List<Long> specIds = List.of();
        if (req.itemType() == ItemType.FG) {
            if (items.findMainItemIdById(id) == null) {
                specIds = items.lockProduct(id);
            } else {
                items.lockById(id);
            }
        }
        Item item = lookup.item(id);
        if (!item.getCode().equals(req.code().trim())) {
            throw new BizException("物料编码创建后不能修改");
        }
        if (item.getItemType() != req.itemType()) {
            throw new BizException("物料类型创建后不能修改");
        }
        String oldFiling = item.getFilingNo();
        String newFiling = item.getItemType() == ItemType.FG ? blankToNull(req.filingNo()) : null;
        boolean filingChanged = !java.util.Objects.equals(oldFiling, newFiling);
        if (filingChanged && !filings.findByFgItemIdAndStatusOrderByIdDesc(id, FilingStatus.FILED).isEmpty()) {
            throw new BizException(item.getName() + " 的备案编号由备案记录决定，修改请到“配方与备案 → 备案登记”登记新的备案");
        }
        // 注销以后不能靠改编号恢复，要重新办理
        if (filingChanged && !filings.findByFgItemIdAndStatusOrderByIdDesc(id, FilingStatus.CANCELLED).isEmpty()) {
            throw new BizException(item.getName() + " 的注册备案已经注销，重新办理请到“配方与备案 → 备案登记”");
        }
        if (filingChanged && filings.findByFgItemIdOrderByIdDesc(id).stream().anyMatch(f -> f.getStatus().isOpen())) {
            throw new BizException(item.getName() + " 有在办的注册备案，不能通过主数据补录编号，请在备案登记中办理");
        }
        Map<String, Object> before = itemFields(item);
        if (item.getItemType() == ItemType.SF) {
            if (req.bulkOfItemId() != null && !req.bulkOfItemId().equals(item.getBulkOfItemId())) {
                throw new BizException(item.getName() + " 所属的成品创建后不能改；属于别的成品的，请另外新增一个半成品");
            }
            if (!item.getUnit().equals(req.unit().trim())) {
                throw new BizException("半成品的单位创建后不能改，用量和库存都按它换算");
            }
            requireBulk(item, req);
        }
        BigDecimal oldNet = item.getNetG();
        applyItem(item, req);
        requireSameProduct(item, before, oldNet, filingChanged, specIds);
        if (filingChanged) {
            recordFilingFromMaster(item);
        }
        for (Long specId : specIds) {
            Item spec = lookup.item(specId);
            Map<String, Object> old = itemFields(spec);
            spec.setShelfMonths(item.getShelfMonths());
            spec.setEyeCare(item.isEyeCare());
            spec.setChildCare(item.isChildCare());
            spec.setCategoryCode(item.getCategoryCode());
            spec.setUsageMethod(item.getUsageMethod());
            spec.setPhMin(item.getPhMin());
            spec.setPhMax(item.getPhMax());
            spec.setFilingNo(item.getFilingNo());
            String synced = FieldDiff.of(old, itemFields(spec));
            if (!synced.isEmpty()) {
                audit.log("修改物料", spec.getCode(), spec.getName() + "：" + synced, "跟随主规格 " + item.getCode());
            }
        }
        String changes = FieldDiff.of(before, itemFields(item));
        audit.log("修改物料", item.getCode(), item.getName() + "：" + (changes.isEmpty() ? "内容没有变化" : changes));
        return item;
    }

    /**
     * 半成品（料体）：属于一个成品的主规格，按重量管理，使用期限由质量部定并写明依据（GMP 第四十四条第二款）。
     * 一个产品只能有一个启用的料体，下灌装单时不用再选；先锁成品再查，同时新增只成一个。
     */
    private void requireBulk(Item item, ItemReq req) {
        if (item.getBulkOfItemId() == null) {
            throw new BizException("请选择这个半成品属于哪个成品");
        }
        Item product = items.lockById(item.getBulkOfItemId()).orElseThrow(() -> BizException.notFound("所属的成品"));
        if (product.getItemType() != ItemType.FG) {
            throw new BizException(product.getName() + " 不是成品，半成品要选它属于哪个成品");
        }
        if (com.cosmetic.scm.domain.rules.BulkRule.grams(req.unit()).isEmpty()) {
            throw new BizException("半成品按重量管理，单位只能是 kg 或 g");
        }
        if (req.shelfDays() == null || blankToNull(req.shelfBasis()) == null) {
            throw new BizException("请填写半成品的使用期限（天）和依据，由质量部按验证结果定");
        }
        if (req.active() != null && !req.active()) {
            return;
        }
        if (product.getMainItemId() != null) {
            throw new BizException(product.getName() + " 是其他规格，半成品请选主规格 " + lookup.item(product.getMainItemId()).getName() + "，各规格共用一个料体");
        }
        if (product.getNetG() == null) {
            throw new BizException(product.getName() + " 没有填净含量（g），料体用量按它折算，请先补上");
        }
        items.findByBulkOfItemIdOrderById(product.getId()).stream().filter(x -> x.isActive() && !x.getId().equals(item.getId())).findFirst().ifPresent(x -> {
            throw new BizException(product.getName() + " 已经有半成品 " + x.getCode() + " " + x.getName() + "，一个产品只用一个；要换新的请先停用它");
        });
    }

    /** 几个规格是同一个产品：保质期、类别、备案编号跟着主规格；配方用量按净含量折算，关联以后净含量不能直接改。 */
    private void requireSameProduct(Item item, Map<String, Object> before, BigDecimal oldNet, boolean filingChanged, List<Long> specIds) {
        boolean netChanged = oldNet == null ? item.getNetG() != null : item.getNetG() == null || oldNet.compareTo(item.getNetG()) != 0;
        if (netChanged && item.getItemType() == ItemType.FG && orders.existsStagedOpen(item.getId())) {
            throw new BizException(item.getName() + " 有没完工的配制或灌装单，料体用量按净含量折算，不能改净含量。请等这些单子完工或取消后再改");
        }
        if (netChanged && (item.getMainItemId() != null || !specIds.isEmpty())) {
            throw new BizException(item.getName() + " 和同一产品的其他规格关联着，原料用量按净含量折算，不能直接改净含量。要改请先在“配方与备案 → 产品和规格”解除关联");
        }
        if (item.getMainItemId() != null && (filingChanged || !java.util.Objects.equals(before.get("保质期（月）"), item.getShelfMonths())
                || !before.get("眼部护肤类").equals(item.isEyeCare()) || !before.get("儿童护肤类").equals(item.isChildCare()))) {
            throw new BizException(item.getName() + " 是其他规格，保质期、眼部和儿童护肤类、备案编号跟着主规格 " + lookup.item(item.getMainItemId()).getName() + "，请改主规格");
        }
        if (item.getMainItemId() != null && item.isActive() && !Boolean.TRUE.equals(before.get("启用")) && !lookup.item(item.getMainItemId()).isActive()) {
            throw new BizException("主规格 " + lookup.item(item.getMainItemId()).getName() + " 已停用，请先启用主规格");
        }
        if (!item.isActive() && Boolean.TRUE.equals(before.get("启用")) && specIds.stream().anyMatch(s -> lookup.item(s).isActive())) {
            throw new BizException(item.getName() + " 是主规格，还有启用的其他规格，不能停用。请先停用其他规格，或者解除关联");
        }
    }

    /**
     * 上线初始化时可以在主数据（或 CSV）里直接填已有的备案编号，这里同时补一条已完成的备案记录。
     * 有了记录之后编号只能走备案登记改，上市放行看到的编号都能追溯到记录。
     */
    private void recordFilingFromMaster(Item item) {
        if (item.getItemType() != ItemType.FG || item.getFilingNo() == null) {
            return;
        }
        ProductFiling f = new ProductFiling();
        f.setFgItemId(item.getId());
        f.setFilingType(FilingType.GENERAL);
        f.setFilingNo(item.getFilingNo());
        f.setStatus(FilingStatus.FILED);
        f.setNote("主数据录入的已有编号，请核对类型和日期");
        f.setCreatedBy(currentUser.usernameOrSystem());
        f.setCreatedAt(time.now());
        filings.save(f);
    }

    private static Map<String, Object> itemFields(Item i) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("名称", i.getName());
        m.put("单位", i.getUnit());
        m.put("INCI", i.getInci());
        m.put("CAS 号", i.getCasNo());
        m.put("限用浓度上限", i.getLimitPct());
        m.put("禁用", i.isBanned());
        m.put("保质期（月）", i.getShelfMonths());
        m.put("备案编号", i.getFilingNo());
        m.put("净含量", i.getNetG());
        m.put("标签净含量", i.getNetLabel());
        m.put("启用", i.isActive());
        m.put("标准成本", i.getStdCost());
        m.put("指导价", i.getListPrice());
        m.put("眼部护肤类", i.isEyeCare());
        m.put("儿童护肤类", i.isChildCare());
        m.put("分类编码", i.getCategoryCode());
        m.put("使用方法", i.getUsageMethod());
        m.put("pH 下限", i.getPhMin());
        m.put("pH 上限", i.getPhMax());
        m.put("标准中文名", i.getStdCnName());
        m.put("半成品使用期限（天）", i.getShelfDays());
        m.put("使用期限依据", i.getShelfBasis());
        return m;
    }

    private void applyItem(Item item, ItemReq req) {
        if (req.itemType() == ItemType.FG && req.shelfMonths() == null) {
            throw new BizException("成品必须填写保质期（月）");
        }
        item.setName(req.name().trim());
        item.setItemType(req.itemType());
        item.setUnit(req.unit().trim());
        item.setInci(blankToNull(req.inci()));
        item.setStdCnName(req.itemType() == ItemType.RM ? blankToNull(req.stdCnName()) : null);
        if (req.casNo() == null || req.casNo().isBlank()) {
            item.setCasNo(null);
        } else {
            item.setCasNo(com.cosmetic.scm.domain.rules.CasNumber.normalize(req.casNo())
                    .orElseThrow(() -> new BizException("CAS 号 " + req.casNo().trim() + " 格式或校验位不对，应为“数字-两位数字-一位校验位”，如 7732-18-5")));
        }
        item.setLimitPct(req.itemType() == ItemType.RM ? req.limitPct() : null);
        item.setBanned(req.itemType() == ItemType.RM && req.banned());
        boolean bulk = req.itemType() == ItemType.SF;
        item.setShelfMonths(bulk ? null : req.shelfMonths());
        item.setShelfDays(bulk ? req.shelfDays() : null);
        item.setShelfBasis(bulk ? blankToNull(req.shelfBasis()) : null);
        item.setFilingNo(req.itemType() == ItemType.FG ? blankToNull(req.filingNo()) : null);
        item.setNetG(req.itemType() == ItemType.FG ? req.netG() : null);
        item.setNetLabel(req.itemType() == ItemType.FG ? blankToNull(req.netLabel()) : null);
        item.setActive(req.active() == null || req.active());
        item.setStdCost(req.stdCost());
        item.setListPrice(req.itemType() == ItemType.FG ? req.listPrice() : null);
        // 留空（旧客户端、没有这一列的导入）保留原值；只有成品有类别与 pH
        boolean fg = req.itemType() == ItemType.FG;
        item.setEyeCare(fg && (req.eyeCare() == null ? item.isEyeCare() : req.eyeCare()));
        item.setChildCare(fg && (req.childCare() == null ? item.isChildCare() : req.childCare()));
        if (fg) {
            String cat = blankToNull(req.categoryCode());
            if (req.categoryCode() != null) item.setCategoryCode(cat);
            String um = blankToNull(req.usageMethod());
            if (um != null) {
                um = um.toUpperCase();
                if (!"RINSE_OFF".equals(um) && !"LEAVE_ON".equals(um)) {
                    throw new BizException("使用方法只能是 RINSE_OFF（淋洗类）或 LEAVE_ON（驻留类）");
                }
                item.setUsageMethod(um);
            } else if (req.usageMethod() != null) {
                item.setUsageMethod(null);
            }
            if (req.phMin() != null && req.phMax() != null && req.phMin().compareTo(req.phMax()) > 0) {
                throw new BizException("pH 下限不能大于 pH 上限");
            }
            if (req.phMin() != null || req.phMax() != null) {
                item.setPhMin(req.phMin());
                item.setPhMax(req.phMax());
            }
        } else {
            item.setCategoryCode(null);
            item.setUsageMethod(null);
            item.setPhMin(null);
            item.setPhMax(null);
        }
    }

    // ---------- 往来单位 ----------

    @Transactional(readOnly = true)
    public List<PartnerView> listPartners() {
        LocalDate today = time.today();
        return partners.findAll().stream()
                .sorted(Comparator.comparing((Partner p) -> p.getKind().ordinal()).thenComparing(Partner::getCode))
                .map(p -> toView(p, today))
                .toList();
    }

    @Transactional
    public PartnerView createPartner(PartnerReq req) {
        if (partners.existsByCode(req.code())) {
            throw new BizException("往来单位编码 " + req.code() + " 已存在");
        }
        Partner p = new Partner();
        p.setCode(req.code().trim());
        applyPartner(p, req);
        partners.save(p);
        audit.log("新增往来单位", p.getCode(), p.getName() + "（" + p.getKind().getLabel() + "）"
                + (p.getKind().audited() ? "，未列入合格名录，待质量部审核" : ""));
        return toView(p, time.today());
    }

    @Transactional
    @com.cosmetic.scm.common.LocksFirst
    public PartnerView updatePartner(Long id, PartnerReq req) {
        // 先锁再读：质量部可能同时在签批审核，整行保存会把刚移出名录的又写回去
        Partner p = partners.lockById(id).orElseThrow(() -> BizException.notFound("往来单位"));
        if (!p.getCode().equals(req.code().trim())) {
            throw new BizException("往来单位编码创建后不能修改");
        }
        Map<String, Object> before = partnerFields(p);
        applyPartner(p, req);
        String changes = FieldDiff.of(before, partnerFields(p));
        audit.log("修改往来单位", p.getCode(), p.getName() + "：" + (changes.isEmpty() ? "内容没有变化" : changes));
        return toView(p, time.today());
    }

    /**
     * 供应商和受托厂在不在合格名录，只由质量部的审核结论决定（SupplierAuditService）：新建的、改了类别的都要先审核。
     * 自有工厂和客户没有审核流程，照填写的值，留空保留原值。
     */
    private static boolean qualifiedOf(Partner p, PartnerReq req) {
        if (!req.kind().audited()) {
            return req.qualified() == null ? p.getId() == null || p.isQualified() : req.qualified();
        }
        if (p.getId() == null || p.getKind() != req.kind()) {
            return false;
        }
        if (req.qualified() != null && req.qualified() != p.isQualified()) {
            throw new BizException(p.getName() + (p.isQualified() ? " 在合格名录内" : " 不在合格名录内")
                    + "，主数据里不能改。请质量部在“质量体系 → 供应商审核”登记审核结论");
        }
        return p.isQualified();
    }

    private void applyPartner(Partner p, PartnerReq req) {
        boolean factory = req.kind() == PartnerKind.OEM || req.kind() == PartnerKind.OWN_FACTORY;
        if (factory && (req.licenseNo() == null || req.licenseNo().isBlank())) {
            throw new BizException("受托生产企业和自有工厂必须登记化妆品生产许可证编号");
        }
        p.setQualified(qualifiedOf(p, req));
        p.setName(req.name().trim());
        p.setKind(req.kind());
        p.setLicenseNo(blankToNull(req.licenseNo()));
        p.setLicenseExpiry(req.licenseExpiry());
        p.setLicenseScope(blankToNull(req.licenseScope()));
        p.setBatchPrefix(factory ? blankToNull(req.batchPrefix()) : null);
        p.setChannel(req.kind() == PartnerKind.CUSTOMER ? blankToNull(req.channel()) : null);
        p.setMinShelfPct(req.kind() == PartnerKind.CUSTOMER && req.minShelfPct() != null ? req.minShelfPct() : 0);
        p.setContact(blankToNull(req.contact()));
        p.setAddress(blankToNull(req.address()));
        p.setCriticalSupplier(req.kind() == PartnerKind.SUPPLIER && req.criticalSupplier());
        p.setTaxId(blankToNull(req.taxId()));
        p.setBankName(blankToNull(req.bankName()));
        p.setBankAccount(blankToNull(req.bankAccount()));
        p.setDefaultCreditDays(req.defaultCreditDays());
        p.setDefaultTaxRate(req.defaultTaxRate());
        p.setFinanceCode(blankToNull(req.financeCode()));
        p.setCreditLimit(req.kind() == PartnerKind.CUSTOMER ? req.creditLimit() : null);
        // 许可项目标注只对生产企业有意义；留空保留原值
        p.setLicenseEyeCare(factory && (req.licenseEyeCare() == null ? p.isLicenseEyeCare() : req.licenseEyeCare()));
        p.setLicenseChildCare(factory && (req.licenseChildCare() == null ? p.isLicenseChildCare() : req.licenseChildCare()));
    }

    public PartnerView toView(Partner p, LocalDate today) {
        String state = "NONE";
        Long daysLeft = null;
        if (p.getLicenseExpiry() != null) {
            daysLeft = ChronoUnit.DAYS.between(today, p.getLicenseExpiry());
            state = daysLeft < 0 ? "EXPIRED" : daysLeft <= LICENSE_WARN_DAYS ? "EXPIRING" : "OK";
        }
        return new PartnerView(p.getId(), p.getCode(), p.getName(), p.getKind(), p.getKind().getLabel(),
                p.getLicenseNo(), p.getLicenseExpiry(), p.getLicenseScope(), state, daysLeft, p.usable(today),
                p.getBatchPrefix(), p.getChannel(), p.getMinShelfPct(), p.getContact(), p.getAddress(),
                p.isQualified(), p.isCriticalSupplier(),
                p.getTaxId(), p.getBankName(), p.getBankAccount(),
                p.getDefaultCreditDays(), p.getDefaultTaxRate(), p.getFinanceCode(), p.getCreditLimit(),
                p.isLicenseEyeCare(), p.isLicenseChildCare());
    }

    private static Map<String, Object> partnerFields(Partner p) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("名称", p.getName());
        m.put("类别", p.getKind().getLabel());
        m.put("资质编号", p.getLicenseNo());
        m.put("资质有效期", p.getLicenseExpiry());
        m.put("许可范围", p.getLicenseScope());
        m.put("批号前缀", p.getBatchPrefix());
        m.put("渠道", p.getChannel());
        m.put("剩余效期接收标准 %", p.getMinShelfPct());
        m.put("联系人", p.getContact());
        m.put("地址", p.getAddress());
        m.put("合格名录", p.isQualified());
        m.put("关键供应商", p.isCriticalSupplier());
        m.put("税号", p.getTaxId());
        m.put("开户银行", p.getBankName());
        m.put("银行账号", p.getBankAccount());
        m.put("默认账期（天）", p.getDefaultCreditDays());
        m.put("默认税率（%）", p.getDefaultTaxRate());
        m.put("财务客商编码", p.getFinanceCode());
        m.put("信用额度", p.getCreditLimit());
        m.put("许可标注眼部护肤类", p.isLicenseEyeCare());
        m.put("许可标注儿童护肤类", p.isLicenseChildCare());
        return m;
    }

    // ---------- 仓库 ----------

    @Transactional(readOnly = true)
    public List<WarehouseView> listWarehouses() {
        Map<Long, Partner> pm = lookup.partnerMap();
        return warehouses.findAll().stream()
                .sorted(Comparator.comparing(Warehouse::getCode))
                .map(w -> toView(w, pm))
                .toList();
    }

    @Transactional
    public WarehouseView createWarehouse(WarehouseReq req) {
        if (warehouses.existsByCode(req.code())) {
            throw new BizException("仓库编码 " + req.code() + " 已存在");
        }
        if (req.partnerId() != null) {
            lookup.partner(req.partnerId());
        }
        Warehouse w = new Warehouse();
        w.setCode(req.code().trim());
        w.setName(req.name().trim());
        w.setKind(req.kind());
        w.setPartnerId(req.partnerId());
        w.setActive(req.active() == null || req.active());
        w.setAddress(blankToNull(req.address()));
        w.setContact(blankToNull(req.contact()));
        warehouses.save(w);
        audit.log("新增仓库", w.getCode(), w.getName() + "（" + w.getKind().getLabel() + "）");
        return toView(w, lookup.partnerMap());
    }

    @Transactional
    public WarehouseView updateWarehouse(Long id, WarehouseReq req) {
        Warehouse w = lookup.warehouse(id);
        if (!w.getCode().equals(req.code().trim())) {
            throw new BizException("仓库编码创建后不能修改");
        }
        if (req.partnerId() != null) {
            lookup.partner(req.partnerId());
        }
        boolean nextActive = req.active() == null ? w.isActive() : req.active();
        if (!nextActive && w.isActive() && stocks.existsByWarehouseIdAndQtyGreaterThan(id, BigDecimal.ZERO)) {
            throw new BizException(w.getName() + " 还有现存库存，请先调拨或清空后再停用");
        }
        Map<String, Object> before = warehouseFields(w);
        w.setName(req.name().trim());
        w.setKind(req.kind());
        w.setPartnerId(req.partnerId());
        w.setActive(nextActive);
        w.setAddress(blankToNull(req.address()));
        w.setContact(blankToNull(req.contact()));
        String changes = FieldDiff.of(before, warehouseFields(w));
        audit.log("修改仓库", w.getCode(), w.getName() + "：" + (changes.isEmpty() ? "内容没有变化" : changes));
        return toView(w, lookup.partnerMap());
    }

    private static Map<String, Object> warehouseFields(Warehouse w) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("名称", w.getName());
        m.put("类型", w.getKind().getLabel());
        m.put("所属单位", w.getPartnerId());
        m.put("启用", w.isActive());
        m.put("地址", w.getAddress());
        m.put("联系人", w.getContact());
        return m;
    }

    private static WarehouseView toView(Warehouse w, Map<Long, Partner> pm) {
        Partner p = w.getPartnerId() == null ? null : pm.get(w.getPartnerId());
        return new WarehouseView(w.getId(), w.getCode(), w.getName(), w.getKind(), w.getKind().getLabel(),
                w.getPartnerId(), p == null ? null : p.getName(),
                w.isActive(), w.getAddress(), w.getContact());
    }

    // ---------- BOM ----------

    @Transactional(readOnly = true)
    public List<BomView> listBoms() {
        Map<Long, Item> im = lookup.itemMap();
        return items.findByItemTypeOrderByCode(ItemType.FG).stream()
                .map(fg -> buildBomView(fg, im))
                .toList();
    }

    @Transactional(readOnly = true)
    public BomView getBom(Long fgItemId) {
        Item fg = requireFg(fgItemId);
        return buildBomView(fg, lookup.itemMap());
    }

    /** 只校验不保存，供页面实时提示。 */
    @Transactional(readOnly = true)
    public List<BomLineView> checkBom(Long fgItemId, BomReq req) {
        Item fg = requireFg(fgItemId);
        return checkedViews(fg, req.lines(), materials(req.lines()));
    }

    private Map<Long, Item> materials(List<BomLineReq> lines) {
        if (lines.isEmpty()) return Map.of();
        return items.findAllById(lines.stream().map(BomLineReq::itemId).distinct().toList()).stream()
                .collect(Collectors.toMap(Item::getId, m -> m));
    }

    private List<MaterialLine> materialLines(List<BomLineReq> lines, Map<Long, Item> im) {
        var materials = lines.stream().map(l -> requireMaterial(im, l.itemId())).toList();
        var rules = regulatory.materialRules(materials);
        return lines.stream().map(l -> new MaterialLine(im.get(l.itemId()), l.qtyPer(), rules.get(l.itemId()))).toList();
    }

    /** 逐行的合规结果，同一物质分在几行里的按合计判断。预检、当前配方和配方版本都用它，和保存、签批时的拦截一致。 */
    public List<BomLineView> checkedViews(Item fg, List<BomLineReq> lines, Map<Long, Item> im) {
        List<MaterialLine> formula = materialLines(lines, im);
        List<FormulaCompliance.Check> checks = new ArrayList<>();
        formula.forEach(l -> checks.add(l.check(fg)));
        for (var excess : RegulatoryService.excesses(fg, formula)) {
            for (int index : excess.indices()) {
                var own = checks.get(index);
                if (!own.blocking()) {
                    checks.set(index, new FormulaCompliance.Check(FormulaCompliance.Level.OVER_LIMIT,
                            own.concentrationPct(), excess.limitPct(), excess.message()));
                }
            }
        }
        List<BomLineView> views = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            MaterialLine l = formula.get(i);
            views.add(lineView(l.item(), l.qtyPer(), lines.get(i).supplyMode(), checks.get(i)));
        }
        return views;
    }

    /**
     * 录入成品的第一版配方，保存后待质量安全负责人签批，签批后才写入 BOM、才能下生产单。
     * 已有配方的不能在这里改，要走“配方与备案”的变更流程。
     */
    @LocksFirst
    @Transactional
    public BomView saveBom(Long fgItemId, BomReq req) {
        // 先锁成品行再检查，同时录入只成一份；和发起配方变更（FormulaService.createDraft）互斥
        items.lockById(fgItemId).orElseThrow(() -> BizException.notFound("成品"));
        Item fg = requireFg(fgItemId);
        if (formulaVersions.findFirstByFgItemIdAndStatus(fgItemId, FormulaStatus.EFFECTIVE).isPresent()) {
            throw new BizException(fg.getName() + " 已有生效配方，修改请到“配方与备案”发起变更，经质量安全负责人签批后生效");
        }
        if (formulaVersions.existsByFgItemIdAndStatusIn(fgItemId, List.of(FormulaStatus.DRAFT, FormulaStatus.PENDING))) {
            throw new BizException(fg.getName() + " 的首版配方已经录入，还没有签批生效；要修改请到“配方与备案”，由质量安全负责人退回后改");
        }
        validateBomLines(fg, req.lines());
        FormulaVersion v = new FormulaVersion();
        v.setFgItemId(fgItemId);
        v.setVersionNo(formulaVersions.findByFgItemIdOrderByVersionNoDesc(fgItemId).stream()
                .mapToInt(FormulaVersion::getVersionNo).max().orElse(0) + 1);
        v.setStatus(FormulaStatus.PENDING);
        v.setChangeNote("首版配方录入");
        v.setCreatedBy(currentUser.usernameOrSystem());
        v.setCreatedAt(time.now());
        v.setSubmittedAt(v.getCreatedAt());
        formulaVersions.save(v);
        int no = 1;
        for (BomLineReq l : req.lines()) {
            FormulaLine line = new FormulaLine();
            line.setVersionId(v.getId());
            line.setLineNo(no++);
            line.setItemId(l.itemId());
            line.setQtyPer(l.qtyPer());
            line.setSupplyMode(l.supplyMode());
            line.setRawProfileId(l.rawProfileId());
            formulaLines.save(line);
        }
        Map<Long, Item> im = lookup.itemMap();
        audit.log("录入首版配方", fg.getCode() + " V" + v.getVersionNo(), describe(req.lines(), im), "待质量安全负责人签批");
        return buildBomView(fg, im);
    }

    /** 禁用、超限和重复物料的校验。配方变更的提交和生效都要过这一关。 */
    public void validateBomLines(Item fg, List<BomLineReq> lines) {
        List<MaterialLine> formula = materialLines(lines, materials(lines));
        List<String> problems = new ArrayList<>();
        for (MaterialLine line : formula) {
            FormulaCompliance.Check c = line.check(fg);
            if (c.blocking()) {
                problems.add(c.message());
            }
        }
        // 同一物料重复录入不算“几个原料”，按重复报
        boolean repeated = lines.stream().map(BomLineReq::itemId).distinct().count() != lines.size();
        if (!repeated) {
            RegulatoryService.excesses(fg, formula).forEach(e -> problems.add(e.message()));
        }
        if (!problems.isEmpty()) {
            throw new BizException("配方合规校验未通过：" + String.join("；", problems));
        }
        if (repeated) {
            throw new BizException("同一物料在 BOM 中只能出现一次");
        }
        if (fg.getMainItemId() != null) {
            requireSameFormula(fg, lines);
        }
    }

    /** 其他规格的原料要和主规格的生效配方一致，按净含量折算；包材不管。 */
    private void requireSameFormula(Item fg, List<BomLineReq> lines) {
        Item main = lookup.item(fg.getMainItemId());
        Map<Long, Item> im = lookup.itemMap();
        List<SpecFormula.Diff> diffs = SpecFormula.diff(rawQty(bomLines(main.getId()), im), main.getNetG(),
                rawQty(lines.stream().map(MasterService::toLine).toList(), im), fg.getNetG());
        if (!diffs.isEmpty()) {
            throw new BizException(fg.getName() + " 的原料要和主规格 " + main.getName() + " 的生效配方一致（按净含量折算）：" + diffs.stream()
                    .map(d -> im.get(d.itemId()).getName() + (d.expected() == null ? " 主规格没有用" : d.actual() == null ? " 少了，应为 " + plain(d.expected())
                            : " 应为 " + plain(d.expected()) + "，现在 " + plain(d.actual()))).collect(Collectors.joining("；")) + "。改原料请在主规格发起配方变更，其他规格会一起更新");
        }
    }

    private static BomLine toLine(BomLineReq r) {
        BomLine l = new BomLine();
        l.setItemId(r.itemId());
        l.setQtyPer(r.qtyPer());
        l.setSupplyMode(r.supplyMode());
        return l;
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    /** 配方里原料的每件用量，按物料 id，保持原来的顺序。 */
    public static Map<Long, BigDecimal> rawQty(List<BomLine> lines, Map<Long, Item> im) {
        Map<Long, BigDecimal> out = new java.util.LinkedHashMap<>();
        lines.stream().filter(l -> im.get(l.getItemId()).getItemType() == ItemType.RM).forEach(l -> out.put(l.getItemId(), l.getQtyPer()));
        return out;
    }

    /** 其他规格的配方内容：原料照主规格的生效配方按净含量折算，包材用自己现在的；原来就有的原料保留自己的供料方式。 */
    public List<BomLineReq> specLines(Item main, Item spec) {
        Map<Long, Item> im = lookup.itemMap();
        List<BomLine> own = bomLines(spec.getId());
        Map<Long, com.cosmetic.scm.domain.SupplyMode> modes = own.stream().collect(Collectors.toMap(BomLine::getItemId, BomLine::getSupplyMode));
        List<BomLineReq> out = new ArrayList<>();
        bomLines(main.getId()).stream().filter(l -> im.get(l.getItemId()).getItemType() == ItemType.RM).forEach(l -> out.add(new BomLineReq(l.getItemId(),
                SpecFormula.scale(l.getQtyPer(), main.getNetG(), spec.getNetG()), modes.getOrDefault(l.getItemId(), l.getSupplyMode()))));
        own.stream().filter(l -> im.get(l.getItemId()).getItemType() != ItemType.RM).forEach(l -> out.add(new BomLineReq(l.getItemId(), l.getQtyPer(), l.getSupplyMode())));
        return out;
    }

    /** 把内容写入当前 BOM。调用方负责校验和版本记录。 */
    public void applyBom(Item fg, List<BomLineReq> lines) {
        Map<Long, Item> im = lookup.itemMap();
        Long fgItemId = fg.getId();
        Bom bom = boms.findByFgItemId(fgItemId).orElseGet(() -> {
            Bom b = new Bom();
            b.setFgItemId(fgItemId);
            return b;
        });
        bom.setUpdatedAt(time.now());
        bom.setUpdatedBy(currentUser.usernameOrSystem());
        boms.save(bom);
        bomLines.deleteByBomId(bom.getId());
        int no = 1;
        for (BomLineReq l : lines) {
            BomLine line = new BomLine();
            line.setBomId(bom.getId());
            line.setLineNo(no++);
            line.setItemId(l.itemId());
            line.setQtyPer(l.qtyPer());
            line.setSupplyMode(l.supplyMode());
            bomLines.save(line);
        }
        audit.log("保存 BOM", fg.getCode(), describe(lines, im));
    }

    private static String describe(List<BomLineReq> lines, Map<Long, Item> im) {
        return lines.stream()
                .map(l -> im.get(l.itemId()).getCode() + "×" + l.qtyPer().stripTrailingZeros().toPlainString() + "(" + l.supplyMode().getLabel() + ")")
                .collect(Collectors.joining("，"));
    }

    /** 当前生效的配方版本号（ID）；还没录入配方时为空。 */
    @Transactional(readOnly = true)
    public Long effectiveVersionId(Long fgItemId) {
        return formulaVersions.findFirstByFgItemIdAndStatus(fgItemId, FormulaStatus.EFFECTIVE).map(FormulaVersion::getId).orElse(null);
    }

    /** 生产单用：读某个配方版本的内容（不是当前 BOM），配方变更后已发料的单子仍按当时的用量。 */
    @Transactional(readOnly = true)
    public List<BomLine> versionLines(Long versionId) {
        return formulaLines.findByVersionIdOrderByLineNo(versionId).stream().map(f -> {
            BomLine l = new BomLine();
            l.setLineNo(f.getLineNo());
            l.setItemId(f.getItemId());
            l.setQtyPer(f.getQtyPer());
            l.setSupplyMode(f.getSupplyMode());
            l.setScrapPct(f.getScrapPct() == null ? BigDecimal.ZERO : f.getScrapPct());
            return l;
        }).toList();
    }

    /** 供生产模块读取 BOM 行。 */
    @Transactional(readOnly = true)
    public List<BomLine> bomLines(Long fgItemId) {
        return boms.findByFgItemId(fgItemId)
                .map(b -> bomLines.findByBomIdOrderByLineNo(b.getId()))
                .orElse(List.of());
    }

    private BomView buildBomView(Item fg, Map<Long, Item> im) {
        return boms.findByFgItemId(fg.getId())
                .map(b -> {
                    List<BomLine> ls = bomLines.findByBomIdOrderByLineNo(b.getId());
                    Cost cost = materialCost(ls, im);
                    return new BomView(fg.getId(), fg.getCode(), fg.getName(), fg.getNetG(), b.getUpdatedAt(), b.getUpdatedBy(),
                            checkedViews(fg, ls.stream().map(l -> new BomLineReq(l.getItemId(), l.getQtyPer(), l.getSupplyMode())).toList(), im),
                            cost.value(), cost.complete(), null);
                })
                .orElseGet(() -> new BomView(fg.getId(), fg.getCode(), fg.getName(), fg.getNetG(), null, null, List.of(), null, false,
                        formulaVersions.findByFgItemIdOrderByVersionNoDesc(fg.getId()).stream()
                                .filter(v -> v.getStatus() == FormulaStatus.DRAFT || v.getStatus() == FormulaStatus.PENDING)
                                .map(v -> v.getStatus().getLabel()).findFirst().orElse(null)));
    }

    private record Cost(BigDecimal value, boolean complete) {
    }

    /** 每件成品的物料成本 = Σ 单耗 × 物料标准成本；有物料没填成本时 complete 为 false。 */
    private static Cost materialCost(List<BomLine> lines, Map<Long, Item> im) {
        if (lines.isEmpty()) {
            return new Cost(null, false);
        }
        BigDecimal sum = BigDecimal.ZERO;
        boolean complete = true;
        for (BomLine l : lines) {
            BigDecimal c = im.get(l.getItemId()).getStdCost();
            if (c == null) {
                complete = false;
            } else {
                sum = sum.add(c.multiply(l.getQtyPer()));
            }
        }
        return new Cost(sum.setScale(4, java.math.RoundingMode.HALF_UP), complete);
    }

    /**
     * 估值用的单位成本：填了标准成本就用标准成本；成品没填时用 BOM 物料成本（物料成本都齐时）；都没有为空。
     * 看板、补货建议换算金额都走这里，口径一致。
     */
    @Transactional(readOnly = true)
    public Map<Long, BigDecimal> unitCosts() {
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, BigDecimal> out = new java.util.HashMap<>();
        for (Item i : im.values()) {
            if (i.getStdCost() != null) {
                out.put(i.getId(), i.getStdCost());
            } else if (i.getItemType() == ItemType.FG) {
                Cost c = materialCost(bomLines(i.getId()), im);
                if (c.complete()) {
                    out.put(i.getId(), c.value());
                }
            } else if (i.getItemType() == ItemType.SF) {
                bulkCost(i, im).ifPresent(c -> out.put(i.getId(), c));
            }
        }
        return out;
    }

    /** 没填标准成本的料体按成品配方里的原料折算，不含配制的加工费。 */
    private java.util.Optional<BigDecimal> bulkCost(Item bulk, Map<Long, Item> im) {
        Item product = im.get(bulk.getBulkOfItemId());
        List<BomLine> raw = bomLines(product.getId()).stream().filter(l -> im.get(l.getItemId()).getItemType() == ItemType.RM).toList();
        Cost c = materialCost(raw, im);
        BigDecimal grams = com.cosmetic.scm.domain.rules.BulkRule.grams(bulk.getUnit()).orElse(null);
        return !c.complete() || product.getNetG() == null || grams == null ? java.util.Optional.empty()
                : java.util.Optional.of(raw.stream().map(l -> im.get(l.getItemId()).getStdCost()
                        .multiply(com.cosmetic.scm.domain.rules.BulkRule.rawPerUnit(l.getQtyPer(), product.getNetG(), grams)))
                        .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(4, java.math.RoundingMode.HALF_UP));
    }

    /** 只看这一行，不和同一配方的其它行合计；原料反查用。 */
    public BomLineView lineView(Item fg, Item m, BigDecimal qtyPer, com.cosmetic.scm.domain.SupplyMode mode) {
        return checkedViews(fg, List.of(new BomLineReq(m.getId(), qtyPer, mode)), Map.of(m.getId(), m)).get(0);
    }

    private static BomLineView lineView(Item m, BigDecimal qtyPer, com.cosmetic.scm.domain.SupplyMode mode, FormulaCompliance.Check c) {
        return new BomLineView(m.getId(), m.getCode(), m.getName(), m.getItemType().name(), m.getUnit(), qtyPer, mode,
                c.level().name(), c.concentrationPct(), c.message());
    }

    private Item requireFg(Long id) {
        Item fg = lookup.item(id);
        if (fg.getItemType() != ItemType.FG) {
            throw new BizException(fg.getName() + " 不是成品，不能维护 BOM");
        }
        return fg;
    }

    private static Item requireMaterial(Map<Long, Item> im, Long id) {
        Item m = im.get(id);
        if (m == null) {
            throw BizException.notFound("物料");
        }
        if (m.getItemType() == ItemType.FG || m.getItemType() == ItemType.SF) {
            throw new BizException("BOM 只能包含原料和包材");
        }
        return m;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
