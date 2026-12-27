package com.cosmetic.scm.plm;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.FormulaStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.rules.FormulaCompliance;
import com.cosmetic.scm.domain.rules.FormulaCost;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.purchase.PoLineRepository;
import com.cosmetic.scm.security.PriceAccess;
import com.cosmetic.scm.sourcing.SupplierPrice;
import com.cosmetic.scm.sourcing.SupplierPriceRepository;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 研发配方时的原料成本试算，只算不保存；包材、损耗和加工费不算（2026-12-23 用户确认先只算原料）。取价顺序见 {@link Basis}，每一行都写明用的是哪种价。
 * 供应商协议价和采购价只给有价格权限的岗位（{@link PriceAccess}）用；其他岗位按主数据的标准成本算，
 * 缺的只提示“没有标准成本”，不透露有没有采购价，可以自己填一个试算单价。
 */
@Service
@RequiredArgsConstructor
public class FormulaCostService {

    private final ItemRepository items;
    private final PartnerRepository partners;
    private final MasterLookup lookup;
    private final FormulaVersionRepository versions;
    private final FormulaLineRepository formulaLines;
    private final SupplierPriceRepository supplierPrices;
    private final PoLineRepository poLines;
    private final TimeProvider time;

    /** 取价方式。没有单价的行按后面的顺序补，都没有就算缺价。 */
    public enum Basis {
        /** 标准成本 → 协议价 → 最近采购价。 */
        STANDARD,
        /** 协议价 → 最近采购价 → 标准成本，看按现在的采购行情要多少钱。 */
        PURCHASE
    }

    /** qtyPer 和 contentPct（占净含量的百分比）填一个；quotePrice 是手填的试算单价，填了就用它。 */
    public record LineReq(@NotNull(message = "请选择物料") Long itemId,
                          @Positive(message = "要大于 0") @Digits(integer = 12, fraction = 6, message = "单耗最多 12 位整数、6 位小数") BigDecimal qtyPer,
                          @Positive(message = "要大于 0") @DecimalMax(value = "100", message = "不能超过 100%") @Digits(integer = 3, fraction = 6, message = "最多 6 位小数") BigDecimal contentPct,
                          @DecimalMin(value = "0", message = "不能为负") @Digits(integer = 14, fraction = 4, message = "最多 14 位整数、4 位小数") BigDecimal quotePrice) {
    }

    /** fgItemId 可以不填（还没建成品时先试算）；成品填了净含量的以主数据为准。lines 里的包材不参与计算，也不返回。 */
    public record CostReq(Long fgItemId,
                          @Positive(message = "要大于 0") @Digits(integer = 14, fraction = 4, message = "最多 14 位整数、4 位小数") BigDecimal netG,
                          Basis basis,
                          @NotEmpty(message = "至少一行物料") @Size(max = 300, message = "一次最多 300 行") @Valid List<LineReq> lines,
                          @DecimalMin(value = "0", message = "损耗率不能为负") @DecimalMax(value = "100", message = "损耗率不能超过 100%") BigDecimal lossPct,
                          @DecimalMin(value = "0", message = "包材成本不能为负") BigDecimal packagingCost,
                          @DecimalMin(value = "0", message = "加工费不能为负") BigDecimal processingFee,
                          @DecimalMin(value = "0", message = "目标售价不能为负") BigDecimal targetPrice) {
        public CostReq(Long fgItemId, BigDecimal netG, Basis basis, List<LineReq> lines) {
            this(fgItemId, netG, basis, lines, null, null, null, null);
        }
    }

    /** source：QUOTE、STANDARD、AGREEMENT、PURCHASE，缺价为空；problem 说明这一行为什么没算进去。 */
    public record LineView(Long itemId, String itemCode, String itemName, String unit, BigDecimal qtyPer,
                           BigDecimal contentPct, BigDecimal unitPrice, String source, String sourceLabel, String sourceDetail,
                           BigDecimal amount, BigDecimal sharePct, String problem) {
    }

    /**
     * rawContentPct：原料含量合计，没有净含量或有不是质量单位的原料时为空；
     * currentRawCost：这个成品生效配方按同样取价算出的原料成本，没有生效配方或缺价时为空。
     */
    public record CostView(Basis basis, BigDecimal netG, List<LineView> lines, BigDecimal rawCost, BigDecimal rawPerKg,
                           BigDecimal rawContentPct, boolean complete, Integer currentVersionNo,
                           BigDecimal currentRawCost, BigDecimal rawDelta,
                           BigDecimal lossPct, BigDecimal lossCost, BigDecimal packagingCost, BigDecimal processingFee,
                           BigDecimal totalUnitCost, BigDecimal targetPrice, BigDecimal grossMarginPct) {
    }

    private record Price(BigDecimal value, String source, String label, String detail) {
    }

    @Transactional(readOnly = true)
    public CostView calculate(CostReq req) {
        boolean canSeePrice = PriceAccess.allowed();
        Basis basis = req.basis() == null ? Basis.STANDARD : req.basis();
        if (basis == Basis.PURCHASE && !canSeePrice) {
            throw new BizException(HttpStatus.FORBIDDEN, "协议价和采购价只对管理员、采购、财务开放，请按标准成本算");
        }
        Item fg = req.fgItemId() == null ? null : lookup.item(req.fgItemId());
        if (fg != null && fg.getItemType() != ItemType.FG) {
            throw new BizException(fg.getName() + " 不是成品");
        }
        BigDecimal netG = fg != null && fg.getNetG() != null ? fg.getNetG() : req.netG();
        FormulaVersion current = fg == null ? null : versions.findFirstByFgItemIdAndStatus(fg.getId(), FormulaStatus.EFFECTIVE).orElse(null);
        List<FormulaLine> currentLines = current == null ? List.of() : formulaLines.findByVersionIdOrderByLineNo(current.getId());

        Set<Long> ids = new LinkedHashSet<>();
        req.lines().forEach(l -> ids.add(l.itemId()));
        currentLines.forEach(l -> ids.add(l.getItemId()));
        Map<Long, Item> im = items.findAllById(ids).stream().collect(Collectors.toMap(Item::getId, Function.identity()));
        for (LineReq l : req.lines()) {
            Item m = im.get(l.itemId());
            if (m == null) {
                throw BizException.notFound("物料");
            }
            if (m.getItemType() == ItemType.FG) {
                throw new BizException("配方只能包含原料和包材，" + m.getName() + " 是成品");
            }
            if ((l.qtyPer() == null) == (l.contentPct() == null)) {
                throw new BizException(m.getName() + "：每件用量和含量要填一个，也只能填一个");
            }
        }
        Map<Long, Price> prices = prices(im.values(), basis, canSeePrice);
        for (LineReq l : req.lines()) {
            if (l.quotePrice() != null) {
                prices.put(l.itemId(), new Price(l.quotePrice(), "QUOTE", "手填单价", null));
            }
        }

        List<LineReq> raw = req.lines().stream().filter(l -> isRaw(im.get(l.itemId()))).toList();
        List<BigDecimal> qtys = raw.stream().map(l -> l.qtyPer() != null ? l.qtyPer()
                : positive(FormulaCost.qtyFromPct(l.contentPct(), netG, im.get(l.itemId()).getUnit()))).toList();
        List<FormulaCost.Line> calc = new ArrayList<>();
        for (int i = 0; i < qtys.size(); i++) {
            calc.add(line(raw.get(i).itemId(), qtys.get(i), prices));
        }
        FormulaCost.Result r = FormulaCost.calculate(calc, netG);

        List<LineView> views = new ArrayList<>();
        BigDecimal contentTotal = netG == null ? null : BigDecimal.ZERO;
        for (int i = 0; i < qtys.size(); i++) {
            LineReq l = raw.get(i);
            Item m = im.get(l.itemId());
            Price p = prices.get(m.getId());
            BigDecimal pct = l.contentPct() != null ? l.contentPct()
                    : FormulaCompliance.check(m.getName(), true, false, null, qtys.get(i), m.getUnit(), netG).concentrationPct();
            contentTotal = contentTotal == null || pct == null ? null : contentTotal.add(pct);
            views.add(new LineView(m.getId(), m.getCode(), m.getName(), m.getUnit(), qtys.get(i), pct,
                    p == null ? null : p.value(), p == null ? null : p.source(), p == null ? null : p.label(), p == null ? null : p.detail(),
                    r.amounts().get(i), r.sharePct().get(i), problem(m, l, qtys.get(i), netG, p, canSeePrice)));
        }

        BigDecimal currentCost = null;
        if (current != null) {
            FormulaCost.Result c = FormulaCost.calculate(currentLines.stream().filter(l -> isRaw(im.get(l.getItemId())))
                    .map(l -> line(l.getItemId(), l.getQtyPer(), prices)).toList(), netG);
            currentCost = c.complete() ? c.rawCost() : null;
        }
        FormulaCost.Comprehensive comp = FormulaCost.comprehensive(r.rawCost(), r.complete(), req.lossPct(), req.packagingCost(), req.processingFee(), req.targetPrice());
        return new CostView(basis, netG, views, r.rawCost(), r.rawPerKg(), contentTotal, r.complete(),
                current == null ? null : current.getVersionNo(), currentCost,
                currentCost == null || !r.complete() ? null : r.rawCost().subtract(currentCost),
                req.lossPct(), comp.lossCost(), comp.packagingCost(), comp.processingFee(),
                comp.totalUnitCost(), req.targetPrice(), comp.grossMarginPct());
    }

    private static boolean isRaw(Item m) {
        return m.getItemType() == ItemType.RM;
    }

    private static FormulaCost.Line line(Long itemId, BigDecimal qty, Map<Long, Price> prices) {
        Price p = prices.get(itemId);
        return new FormulaCost.Line(qty, p == null ? null : p.value());
    }

    private static BigDecimal positive(BigDecimal v) {
        return v == null || v.signum() <= 0 ? null : v;
    }

    private static String problem(Item m, LineReq l, BigDecimal qty, BigDecimal netG, Price price, boolean canSeePrice) {
        if (qty == null) {
            if (netG == null) {
                return "按含量算要先填净含量";
            }
            return FormulaCompliance.toGrams(BigDecimal.ONE, m.getUnit()) == null
                    ? "单位是“" + m.getUnit() + "”，不能按含量换算，请改填每件用量"
                    : "换算后不足 0.000001 " + m.getUnit() + "，请把物料单位改小或提高含量";
        }
        if (price == null) {
            return canSeePrice ? "没有标准成本、协议价和采购价，请手填单价" : "没有标准成本，请手填单价或请采购补上";
        }
        return null;
    }

    /** 每个物料取一个价；没有的不放进结果。 */
    private Map<Long, Price> prices(Collection<Item> materials, Basis basis, boolean canSeePrice) {
        Map<Long, Price> standard = new HashMap<>();
        materials.stream().filter(m -> m.getStdCost() != null)
                .forEach(m -> standard.put(m.getId(), new Price(m.getStdCost(), "STANDARD", "标准成本", null)));
        if (!canSeePrice) {
            return standard;
        }
        List<Long> ids = materials.stream().map(Item::getId).toList();
        Map<Long, Price> purchase = new HashMap<>();
        poLines.latestPricedByItemIdIn(ids).forEach(l -> purchase.put(l.getItemId(), new Price(l.getUnitPrice(), "PURCHASE", "最近采购价", null)));
        purchase.putAll(agreements(ids));
        Map<Long, Price> out = new HashMap<>(basis == Basis.STANDARD ? purchase : standard);
        out.putAll(basis == Basis.STANDARD ? standard : purchase);
        return out;
    }

    /** 今天有效的协议价：每家供应商取生效日期最新的一条，几家都有时取最低的；不在合格名录的不能下单，不算。 */
    private Map<Long, Price> agreements(List<Long> itemIds) {
        LocalDate today = time.today();
        Map<Long, Map<Long, SupplierPrice>> latest = new HashMap<>();
        for (SupplierPrice p : supplierPrices.findByItemIdInAndActiveTrueOrderByValidFromDescIdDesc(itemIds)) {
            if (p.isEffectiveOn(today)) {
                latest.computeIfAbsent(p.getItemId(), k -> new HashMap<>()).putIfAbsent(p.getSupplierId(), p);
            }
        }
        Set<Long> supplierIds = latest.values().stream().flatMap(m -> m.keySet().stream()).collect(Collectors.toSet());
        Map<Long, Partner> suppliers = partners.findAllById(supplierIds).stream().filter(Partner::isQualified)
                .collect(Collectors.toMap(Partner::getId, Function.identity()));
        Map<Long, Price> out = new HashMap<>();
        latest.forEach((itemId, bySupplier) -> bySupplier.values().stream().filter(p -> suppliers.containsKey(p.getSupplierId()))
                .min(java.util.Comparator.comparing(SupplierPrice::getUnitPrice).thenComparing(SupplierPrice::getId))
                .ifPresent(p -> out.put(itemId, new Price(p.getUnitPrice(), "AGREEMENT", "协议价", suppliers.get(p.getSupplierId()).getName()))));
        return out;
    }
}
