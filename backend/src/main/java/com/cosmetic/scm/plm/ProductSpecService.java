package com.cosmetic.scm.plm;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.FormulaStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.StandardStatus;
import com.cosmetic.scm.domain.rules.SpecFormula;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterDtos.BomLineReq;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.MasterService;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 产品和规格。同一产品只有净含量、包装不同的几个成品，选一个作主规格，其他的挂在它下面：
 * 注册备案、合规资料、执行的标准只在主规格登记一次；原料用量按净含量折算，主规格改配方时一起更新。
 * 每个规格仍有自己的物料编码、包材、标签设计稿、质量标准、库存和批次。
 */
@Service
@RequiredArgsConstructor
public class ProductSpecService {

    private final ItemRepository items;
    private final FormulaVersionRepository versions;
    private final ProductFilingRepository filings;
    private final ProductStandardRepository standards;
    private final MfgOrderRepository orders;
    private final MasterService master;
    private final MasterLookup lookup;
    private final SignatureService signature;
    private final AuditService audit;

    public record LinkReq(@NotNull(message = "请选择其他规格") Long itemId, @NotBlank(message = "请写明依据，例如同一备案凭证") @Size(max = 300) String reason,
                          @NotBlank(message = "请输入签批密码") String password) {
    }

    public record UnlinkReq(@NotBlank(message = "请写明原因") @Size(max = 300) String reason, @NotBlank(message = "请输入签批密码") String password) {
    }

    /** versionNo：生效的配方版本，还没有的为空。 */
    public record SpecRow(Long itemId, String code, String name, BigDecimal netG, String netLabel, boolean active, Integer versionNo) {
    }

    /** 一个产品。specs 不含主规格自己；只有一个规格的为空。 */
    public record ProductRow(SpecRow main, Integer shelfMonths, String filingNo, List<SpecRow> specs) {
    }

    @Transactional(readOnly = true)
    public List<ProductRow> list() {
        List<Item> fgs = items.findByItemTypeOrderByCode(ItemType.FG);
        Map<Long, Integer> effective = versions.findByStatus(FormulaStatus.EFFECTIVE).stream()
                .collect(Collectors.toMap(FormulaVersion::getFgItemId, FormulaVersion::getVersionNo, Math::max));
        Function<Item, SpecRow> row = i -> new SpecRow(i.getId(), i.getCode(), i.getName(), i.getNetG(), i.getNetLabel(), i.isActive(), effective.get(i.getId()));
        Map<Long, List<Item>> specs = fgs.stream().filter(i -> i.getMainItemId() != null).collect(Collectors.groupingBy(Item::getMainItemId));
        return fgs.stream().filter(i -> i.getMainItemId() == null)
                .map(i -> new ProductRow(row.apply(i), i.getShelfMonths(), i.getFilingNo(), specs.getOrDefault(i.getId(), List.of()).stream().map(row).toList()))
                .sorted(Comparator.comparing((ProductRow p) -> p.specs().isEmpty())).toList();
    }

    /** 录入其他规格的首版配方时带出折算好的原料行，也用来把草稿里的原料对齐主规格。 */
    @Transactional(readOnly = true)
    public List<BomLineReq> formulaLines(Long specItemId) {
        Item spec = lookup.item(specItemId);
        if (spec.getMainItemId() == null) {
            throw new BizException(spec.getName() + " 不是其他规格，没有可以折算的主规格配方");
        }
        return master.specLines(lookup.item(spec.getMainItemId()), spec);
    }

    /** 关联其他规格。几个规格共用注册备案和安全评估，由质量安全负责人确认是同一产品。 */
    @LocksFirst
    @Transactional
    public void link(Long mainId, LinkReq req) {
        items.lockByIds(List.of(mainId, req.itemId()));
        AppUser signer = signature.verify(req.password());
        Item main = fg(mainId);
        Item spec = fg(req.itemId());
        if (mainId.equals(req.itemId())) {
            throw new BizException("主规格和其他规格不能是同一个成品");
        }
        if (main.getMainItemId() != null) {
            throw new BizException(main.getName() + " 自己是其他规格，请关联到它的主规格 " + lookup.item(main.getMainItemId()).getName());
        }
        if (spec.getMainItemId() != null || !items.findSpecIds(spec.getId()).isEmpty()) {
            throw new BizException(spec.getName() + " 已经和别的规格关联，请先解除");
        }
        if (spec.isActive() && !main.isActive()) {
            throw new BizException("主规格 " + main.getName() + " 已停用，不能关联启用的规格。请先启用主规格，或者选启用的规格作主规格");
        }
        // 几个规格灌装的是同一种料体，半成品只建在主规格上
        items.findByBulkOfItemIdOrderById(spec.getId()).stream().filter(Item::isActive).findFirst().ifPresent(b -> {
            throw new BizException(spec.getName() + " 登记了半成品 " + b.getName() + "，关联以后共用主规格的半成品，请先停用它");
        });
        requireSame(main, spec);
        requireFiling(main, spec);
        // 关联以后只看主规格的标准，这一版就没有地方签批了
        standards.findFirstByFgItemIdAndStatusOrderByVersionNoDesc(spec.getId(), StandardStatus.PENDING).ifPresent(s -> {
            throw new BizException(spec.getName() + " 还有待签批的产品执行的标准（第 " + s.getVersionNo() + " 版），请先签批或退回");
        });
        FormulaVersion base = versions.findFirstByFgItemIdAndStatus(mainId, FormulaStatus.EFFECTIVE)
                .orElseThrow(() -> new BizException(main.getName() + " 还没有生效配方，请先签批主规格的配方"));
        FormulaVersion own = versions.findFirstByFgItemIdAndStatus(spec.getId(), FormulaStatus.EFFECTIVE).orElse(null);
        if (own != null) {
            requireSameFormula(main, spec);
            own.setMainVersionId(base.getId());
            versions.save(own);
        }
        String filingNo = spec.getFilingNo();
        items.setMainItem(spec.getId(), mainId, main.getFilingNo());
        audit.log("关联产品规格", spec.getCode(), spec.getName() + " → 主规格 " + main.getCode() + " " + main.getName()
                + (Objects.equals(filingNo, main.getFilingNo()) ? "" : "，备案编号 " + Objects.toString(filingNo, "空") + " → " + Objects.toString(main.getFilingNo(), "空"))
                + "，签批人 " + signer.getUsername(), req.reason().trim());
    }

    private static void requireSame(Item main, Item spec) {
        List<String> diff = new ArrayList<>();
        if (!Objects.equals(main.getShelfMonths(), spec.getShelfMonths())) {
            diff.add("保质期（" + main.getShelfMonths() + " 和 " + spec.getShelfMonths() + " 个月）");
        }
        if (main.isEyeCare() != spec.isEyeCare() || main.isChildCare() != spec.isChildCare()) {
            diff.add("眼部、儿童护肤类标注");
        }
        if (!diff.isEmpty()) {
            throw new BizException("同一产品的" + String.join("、", diff) + "要一致，请先核对主数据");
        }
        for (Item i : List.of(main, spec)) {
            if (i.getNetG() == null || i.getNetG().signum() <= 0) {
                throw new BizException(i.getName() + " 没有填净含量（g），原料用量没法折算，请先在主数据补上");
            }
        }
    }

    /** 注册备案以主规格为准：其他规格自己有的要是同一个编号，没有在办的，也没有注销过。 */
    private void requireFiling(Item main, Item spec) {
        List<ProductFiling> own = filings.findByFgItemIdOrderByIdDesc(spec.getId());
        if (own.stream().anyMatch(f -> f.getStatus().isOpen())) {
            throw new BizException(spec.getName() + " 还有在办的注册备案，请先办完或撤回");
        }
        if (own.stream().anyMatch(f -> f.getStatus() == FilingStatus.CANCELLED)) {
            throw new BizException(spec.getName() + " 的注册备案注销过，不能并到别的产品");
        }
        List<ProductFiling> mains = filings.findByFgItemIdOrderByIdDesc(main.getId());
        if (ProductRegistrations.current(mains).isEmpty() && mains.stream().anyMatch(f -> f.getStatus() == FilingStatus.CANCELLED)) {
            throw new BizException("主规格 " + main.getName() + " 的注册备案已经注销，重新办好以后再关联");
        }
        if (spec.getFilingNo() != null && !spec.getFilingNo().equals(main.getFilingNo())) {
            throw new BizException(spec.getName() + " 的备案编号是 " + spec.getFilingNo() + "，主规格是 " + Objects.toString(main.getFilingNo(), "空")
                    + "。编号不同的是两个产品，不能关联" + (main.getFilingNo() == null ? "；备案办在这个规格上的，请反过来选它作主规格" : ""));
        }
    }

    private void requireSameFormula(Item main, Item spec) {
        Map<Long, Item> im = lookup.itemMap();
        List<String> diff = SpecFormula.diff(MasterService.rawQty(master.bomLines(main.getId()), im), main.getNetG(),
                MasterService.rawQty(master.bomLines(spec.getId()), im), spec.getNetG()).stream().map(d -> im.get(d.itemId()).getName()).toList();
        if (!diff.isEmpty()) {
            throw new BizException("按净含量折算后，" + spec.getName() + " 和主规格的配方不一致：" + String.join("、", diff) + "。确实是同一产品的，先把配方改一致再关联");
        }
    }

    /** 解除关联：以后要自己办注册备案。关联之前自己有备案记录的恢复原来的编号。 */
    @LocksFirst
    @Transactional
    public void unlink(Long mainId, Long specId, UnlinkReq req) {
        items.lockByIds(List.of(mainId, specId));
        AppUser signer = signature.verify(req.password());
        Item spec = fg(specId);
        if (!mainId.equals(spec.getMainItemId())) {
            throw new BizException(spec.getName() + " 没有关联到这个主规格");
        }
        List<String> open = orders.findByProductIdInAndStatusInOrderByIdAsc(List.of(specId), List.of(MoStatus.PLANNED, MoStatus.ISSUED)).stream().map(MfgOrder::getMoNo).toList();
        if (!open.isEmpty()) {
            throw new BizException(spec.getName() + " 还有没完工的生产单 " + String.join("、", open) + "，解除后没有注册备案，不能放行。请先完工或取消");
        }
        String own = ProductRegistrations.current(filings.findByFgItemIdAndStatusOrderByIdDesc(specId, FilingStatus.FILED)).map(ProductFiling::getFilingNo).orElse(null);
        versions.findFirstByFgItemIdAndStatus(specId, FormulaStatus.EFFECTIVE).ifPresent(v -> {
            v.setMainVersionId(null);
            versions.save(v);
        });
        items.setMainItem(specId, null, own);
        audit.log("解除产品规格", spec.getCode(), spec.getName() + " 和主规格 " + lookup.item(mainId).getCode() + " 解除关联，备案编号"
                + (own == null ? "清空，要另办注册备案" : "恢复为 " + own) + "，签批人 " + signer.getUsername(), req.reason().trim());
    }

    private Item fg(Long id) {
        Item i = lookup.item(id);
        if (i.getItemType() != ItemType.FG) {
            throw new BizException(i.getName() + " 不是成品");
        }
        return i;
    }
}
