package com.cosmetic.scm.plm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ControlMeasure;
import com.cosmetic.scm.domain.FormulaStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.SpecStatus;
import com.cosmetic.scm.domain.StandardStatus;
import com.cosmetic.scm.domain.rules.StandardRule;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.quality.QualitySpec;
import com.cosmetic.scm.quality.QualitySpecLine;
import com.cosmetic.scm.quality.QualitySpecLineRepository;
import com.cosmetic.scm.quality.QualitySpecRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

/**
 * 产品执行的标准齐不齐、和配方、主数据、质量标准对不对得上。只读，只依赖仓库接口：页签、备案审核参考、新品上市检查、总览和上线检查共用。
 * 现行的是注册备案填报的那一版；还没备案的看最近签批的一版。返回的文字所有内部岗位都能看到，不写原料名称。
 */
@Component
@RequiredArgsConstructor
public class ProductStandards {

    private final ItemRepository items;
    private final FormulaVersionRepository versions;
    private final FormulaLineRepository formulaLines;
    private final ProductFilingRepository filings;
    private final ProductStandardRepository standards;
    private final ProductStandardIngredientRepository ingredients;
    private final ProductStandardLineRepository lines;
    private final QualitySpecRepository specs;
    private final QualitySpecLineRepository specLines;
    private final TimeProvider time;

    /** OK 对得上；CHECK 有要处理的；PENDING 只有待签批的；MISSING 没有。 */
    public enum State {
        OK("齐全"), CHECK("要处理"), PENDING("待签批"), MISSING("没有登记");

        private final String label;

        State(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    /** filingId：现行注册备案；filedVersion：它填报的是第几版；approvedVersion：最近签批的一版；pendingVersion：待签批的一版。 */
    public record Row(Long fgItemId, String fgCode, String fgName, String filingNo, Long filingId, Long filedStandardId, Integer filedVersion,
                      Long approvedStandardId, Integer approvedVersion, Integer pendingVersion, State state, String stateLabel, List<String> problems) {
        public boolean ok() {
            return state == State.OK;
        }

        public String describe() {
            Integer v = filedVersion != null ? filedVersion : approvedVersion;
            return ok() ? "第 " + v + " 版" + (filedVersion == null ? "已签批，备案时一并提交" : "，编号 " + filingNo) : problems.isEmpty() ? stateLabel : String.join("；", problems);
        }
    }

    private record Facts(Map<Long, List<ProductStandard>> standards, Map<Long, Set<Long>> ingredients, Map<Long, List<ProductStandardLine>> lines,
                         Map<Long, Set<Long>> formula, Map<Long, List<Item>> skus, Map<Long, List<QualitySpecLine>> specs) {
    }

    /** 启用的、有生效配方的产品，按主规格列。 */
    public List<Row> all() {
        Map<Long, FormulaVersion> effective = versions.findByStatus(FormulaStatus.EFFECTIVE).stream()
                .collect(Collectors.toMap(FormulaVersion::getFgItemId, Function.identity(), (a, b) -> a));
        return rows(items.findAllById(effective.keySet()).stream().filter(i -> i.isActive() && i.getItemType() == ItemType.FG && i.getMainItemId() == null)
                .sorted(Comparator.comparing(Item::getCode)).toList(), effective);
    }

    /** 一个产品；其他规格看主规格的。没有生效配方的返回 null。 */
    public Row of(Item item) {
        Item fg = item.getMainItemId() == null ? item : items.findById(item.getMainItemId()).orElseThrow();
        return versions.findFirstByFgItemIdAndStatus(fg.getId(), FormulaStatus.EFFECTIVE).map(v -> rows(List.of(fg), Map.of(fg.getId(), v)).get(0)).orElse(null);
    }

    /** 一条在办的注册备案：按它的配方版本核对最近签批的一版。没有问题的返回空。 */
    List<String> forFiling(Item fg, FormulaVersion v, ProductStandard s) {
        return problems(fg, v, s, load(List.of(fg), List.of(v)));
    }

    private List<Row> rows(List<Item> fgs, Map<Long, FormulaVersion> effective) {
        if (fgs.isEmpty()) {
            return List.of();
        }
        List<Long> ids = fgs.stream().map(Item::getId).toList();
        Map<Long, ProductRegistrations.Status> registered = ProductRegistrations.of(filings, ids, time.today());
        Map<Long, Long> filed = new HashMap<>();
        filings.findAllById(registered.values().stream().map(ProductRegistrations.Status::filingId).filter(Objects::nonNull).toList())
                .forEach(f -> filed.put(f.getId(), f.getStandardId()));
        Facts x = load(fgs, ids.stream().map(effective::get).toList());
        return fgs.stream().map(fg -> row(fg, effective.get(fg.getId()), registered.get(fg.getId()), filed, x)).toList();
    }

    private Facts load(List<Item> fgs, List<FormulaVersion> formulaVersions) {
        List<Long> ids = fgs.stream().map(Item::getId).toList();
        Map<Long, List<ProductStandard>> byItem = standards.findByFgItemIdInAndStatusIn(ids, List.of(StandardStatus.APPROVED, StandardStatus.PENDING)).stream()
                .sorted(Comparator.comparing(ProductStandard::getVersionNo).reversed()).collect(Collectors.groupingBy(ProductStandard::getFgItemId));
        List<Long> standardIds = byItem.values().stream().flatMap(List::stream).map(ProductStandard::getId).toList();
        Set<Long> versionIds = formulaVersions.stream().map(FormulaVersion::getId).collect(Collectors.toSet());
        List<FormulaLine> formula = formulaLines.findByVersionIdIn(versionIds);
        Set<Long> raw = items.findAllById(formula.stream().map(FormulaLine::getItemId).collect(Collectors.toSet())).stream()
                .filter(i -> i.getItemType() == ItemType.RM).map(Item::getId).collect(Collectors.toSet());
        // 其他规格的质量标准也要和执行的标准对得上
        Map<Long, List<Item>> skus = new HashMap<>();
        Stream.concat(fgs.stream(), items.findByMainItemIdIsNotNull().stream().filter(i -> i.isActive() && ids.contains(i.getMainItemId())))
                .forEach(i -> skus.computeIfAbsent(i.productItemId(), k -> new ArrayList<>()).add(i));
        List<QualitySpec> effective = specs.findByItemIdInAndStatusIn(skus.values().stream().flatMap(List::stream).map(Item::getId).toList(), List.of(SpecStatus.EFFECTIVE));
        Map<Long, List<QualitySpecLine>> bySpec = specLines.findBySpecIdIn(effective.stream().map(QualitySpec::getId).toList()).stream()
                .collect(Collectors.groupingBy(QualitySpecLine::getSpecId));
        return new Facts(byItem,
                ingredients.findByStandardIdInOrderByStandardIdAscLineNoAsc(standardIds).stream()
                        .collect(Collectors.groupingBy(ProductStandardIngredient::getStandardId, Collectors.mapping(ProductStandardIngredient::getItemId, Collectors.toSet()))),
                lines.findByStandardIdInOrderByStandardIdAscLineNoAsc(standardIds).stream().collect(Collectors.groupingBy(ProductStandardLine::getStandardId)),
                formula.stream().filter(l -> raw.contains(l.getItemId()))
                        .collect(Collectors.groupingBy(FormulaLine::getVersionId, Collectors.mapping(FormulaLine::getItemId, Collectors.toSet()))),
                skus, effective.stream().collect(Collectors.toMap(QualitySpec::getItemId, s -> bySpec.getOrDefault(s.getId(), List.of()), (a, b) -> a)));
    }

    private Row row(Item fg, FormulaVersion v, ProductRegistrations.Status registered, Map<Long, Long> filed, Facts x) {
        List<ProductStandard> mine = x.standards().getOrDefault(fg.getId(), List.of());
        ProductStandard approved = first(mine, StandardStatus.APPROVED);
        ProductStandard pending = first(mine, StandardStatus.PENDING);
        Long filedId = registered.filingId() == null ? null : filed.get(registered.filingId());
        ProductStandard current = mine.stream().filter(s -> s.getId().equals(filedId)).findFirst().orElse(null);
        List<String> problems = new ArrayList<>();
        if (approved != null) {
            if (registered.filingId() != null && current == null) {
                problems.add("现行注册备案还没有登记填报的是哪一版");
            } else if (current != null && !approved.getId().equals(current.getId())) {
                problems.add("第 " + approved.getVersionNo() + " 版已签批，注册备案还是第 " + current.getVersionNo() + " 版，要办理变更");
            }
            problems.addAll(problems(fg, v, current != null ? current : approved, x));
        }
        State state = approved == null ? (pending == null ? State.MISSING : State.PENDING) : problems.isEmpty() ? State.OK : State.CHECK;
        return new Row(fg.getId(), fg.getCode(), fg.getName(), fg.getFilingNo(), registered.filingId(), filedId, current == null ? null : current.getVersionNo(),
                approved == null ? null : approved.getId(), approved == null ? null : approved.getVersionNo(), pending == null ? null : pending.getVersionNo(),
                state, state.getLabel(), problems);
    }

    private static ProductStandard first(List<ProductStandard> mine, StandardStatus status) {
        return mine.stream().filter(s -> s.getStatus() == status).findFirst().orElse(null);
    }

    private static List<String> problems(Item fg, FormulaVersion v, ProductStandard s, Facts x) {
        List<String> out = new ArrayList<>();
        if (!x.ingredients().getOrDefault(s.getId(), Set.of()).equals(x.formula().getOrDefault(v.getId(), Set.of()))) {
            out.add("全成分和配方 V" + v.getVersionNo() + " 的原料不一致");
        }
        if (!s.getShelfMonths().equals(fg.getShelfMonths())) {
            out.add("使用期限是 " + s.getShelfMonths() + " 个月，主数据的保质期是 " + fg.getShelfMonths() + " 个月");
        }
        List<StandardRule.Indicator> indicators = x.lines().getOrDefault(s.getId(), List.of()).stream()
                .map(l -> new StandardRule.Indicator(l.getName(), l.getMinValue(), l.getMaxValue(), l.getUnit(), measures(l).contains(ControlMeasure.BATCH_TEST))).toList();
        List<Item> skus = x.skus().getOrDefault(fg.getId(), List.of(fg));
        Set<String> seen = new HashSet<>();
        for (Item sku : skus) {
            List<QualitySpecLine> spec = x.specs().get(sku.getId());
            if (spec == null) {
                continue; // 没有质量标准的由“成品出厂检验”提醒
            }
            StandardRule.problems(indicators, spec.stream().map(l -> new StandardRule.Tested(l.getName(), l.getMinValue(), l.getMaxValue(), l.getUnit(), l.isFactoryTest())).toList())
                    .stream().map(p -> skus.size() == 1 ? p : sku.getCode() + "：" + p).filter(seen::add).forEach(out::add);
        }
        return out;
    }

    static List<ControlMeasure> measures(ProductStandardLine l) {
        return l.getMeasures() == null ? List.of() : Arrays.stream(l.getMeasures().split(",")).map(ControlMeasure::valueOf).toList();
    }

    /** 某个配方版本的原料，按配方里的顺序。 */
    List<Item> rawMaterials(Long versionId) {
        Collection<FormulaLine> all = formulaLines.findByVersionIdOrderByLineNo(versionId);
        Map<Long, Item> im = items.findAllById(all.stream().map(FormulaLine::getItemId).toList()).stream().collect(Collectors.toMap(Item::getId, Function.identity()));
        return all.stream().map(l -> im.get(l.getItemId())).filter(i -> i.getItemType() == ItemType.RM).toList();
    }
}
