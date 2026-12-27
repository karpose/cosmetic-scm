package com.cosmetic.scm.plm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ComplianceDocStatus;
import com.cosmetic.scm.domain.ComplianceDocType;
import com.cosmetic.scm.domain.EfficacyClaim;
import com.cosmetic.scm.domain.EvalMethod;
import com.cosmetic.scm.domain.FormulaStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.TestCategory;
import com.cosmetic.scm.domain.rules.EvidenceRule;
import com.cosmetic.scm.domain.rules.EvidenceRule.Claimed;
import com.cosmetic.scm.domain.rules.RegistrationRule;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

/**
 * 成品的检验报告和功效依据齐不齐，只读，只依赖仓库接口。检验和功效页签、上市检查、备案审核参考、总览和上线检查共用。
 * 只认对应配方版本、已签批的资料；共用别的产品报告的，代表产品那份作废后也不再算。
 */
@Component
@RequiredArgsConstructor
public class ProductEvidence {

    private static final List<ComplianceDocType> TYPES = List.of(ComplianceDocType.TEST_REPORT, ComplianceDocType.EFFICACY);

    private final ItemRepository items;
    private final PartnerRepository partners;
    private final FormulaVersionRepository versions;
    private final ProductFilingRepository filings;
    private final FilingFactoryRepository filingFactories;
    private final ProductClaimRepository claims;
    private final ComplianceDocRepository docs;
    private final ComplianceTestLineRepository testLines;
    private final ComplianceClaimLineRepository claimLines;
    private final TimeProvider time;

    /** OK 齐了；PENDING 登记了还没签批；MISSING 缺或不够用；NA 不要求。 */
    public enum State { OK, PENDING, MISSING, NA }

    /** 要有的一项。test：检验报告；否则是功效宣称。 */
    public record Need(boolean test, String title, State state, String detail) {
        public boolean open() {
            return state == State.PENDING || state == State.MISSING;
        }
    }

    public record ClaimView(EfficacyClaim claim, String label, String detail, boolean physicalOnly, boolean hairOnly, boolean exempt, String requirement) {
    }

    public record Row(Long fgItemId, String fgCode, String fgName, Long versionId, Integer versionNo, boolean special, String filingNo,
                      List<ClaimView> claims, List<Need> needs) {
        public long gaps() {
            return needs.stream().filter(Need::open).count();
        }

        /** 没齐的几项，一句话；都齐了返回 null。 */
        public String problem(boolean test) {
            String s = needs.stream().filter(n -> n.test() == test && n.open()).map(n -> n.title() + "：" + n.detail()).collect(Collectors.joining("；"));
            return s.isEmpty() ? null : s;
        }
    }

    /** 按哪个配方版本、哪些生产企业判断。registered：已经完成注册备案，功效依据摘要要公布。 */
    private record Scope(Item fg, FormulaVersion version, boolean specialFiling, String filingNo, Set<Long> factoryIds) {
        boolean registered() {
            return filingNo != null;
        }
    }

    private record Facts(Map<Long, List<ProductClaim>> claims, Map<Long, List<ComplianceDoc>> docs, Map<Long, List<ComplianceTestLine>> tests,
                         Map<Long, List<ComplianceClaimLine>> efficacy, Set<Long> validSources, Map<Long, String> partnerNames) {
    }

    /** 启用的、有生效配方的产品；其他规格共用主规格的资料，不单独列。 */
    public List<Row> all() {
        Map<Long, FormulaVersion> effective = versions.findByStatus(FormulaStatus.EFFECTIVE).stream()
                .collect(Collectors.toMap(FormulaVersion::getFgItemId, Function.identity(), (a, b) -> a));
        return current(items.findAllById(effective.keySet()).stream().filter(i -> i.isActive() && i.getItemType() == ItemType.FG && i.getMainItemId() == null)
                .sorted(Comparator.comparing(Item::getCode)).toList(), effective);
    }

    /** 一个成品按现行注册备案和生效配方判断；没有生效配方的返回 null。 */
    public Row of(Item item) {
        // 其他规格看主规格的
        Item fg = item.getMainItemId() == null ? item : items.findById(item.getMainItemId()).orElseThrow();
        return versions.findFirstByFgItemIdAndStatus(fg.getId(), FormulaStatus.EFFECTIVE).map(v -> current(List.of(fg), Map.of(fg.getId(), v)).get(0)).orElse(null);
    }

    /** 一条在办的注册备案按它自己的配方版本和填报的生产企业判断。 */
    Row forFiling(Item fg, FormulaVersion v, ProductFiling f) {
        Set<Long> factories = FilingFactories.load(filingFactories, List.of(f.getId())).getOrDefault(f.getId(), Set.of());
        return rows(List.of(new Scope(fg, v, ProductRegistrations.isSpecial(f), null, factories))).get(0);
    }

    private List<Row> current(List<Item> fgs, Map<Long, FormulaVersion> effective) {
        Map<Long, ProductRegistrations.Status> registered = ProductRegistrations.of(filings, fgs.stream().map(Item::getId).toList(), time.today());
        Map<Long, Set<Long>> listed = FilingFactories.load(filingFactories, registered.values().stream().map(ProductRegistrations.Status::filingId).toList());
        return rows(fgs.stream().map(fg -> {
            ProductRegistrations.Status s = registered.get(fg.getId());
            boolean special = s.filed() != null ? s.filed().special() : s.state() == RegistrationRule.State.SPECIAL_PENDING;
            return new Scope(fg, effective.get(fg.getId()), special, s.filed() == null ? null : s.filed().filingNo(),
                    s.filingId() == null ? Set.of() : listed.getOrDefault(s.filingId(), Set.of()));
        }).toList());
    }

    static Claimed claimed(ProductClaim c) {
        return new Claimed(c.getClaim(), c.isPhysicalOnly(), c.isHairOnly());
    }

    /** 登记和签批资料时按现在的情况核对用。 */
    EvidenceRule.Product product(Item fg) {
        ProductRegistrations.Status s = ProductRegistrations.of(filings, List.of(fg.getId()), time.today()).get(fg.getId());
        List<Claimed> mine = claims.findByFgItemIdInOrderById(List.of(fg.getId())).stream().map(ProductEvidence::claimed).toList();
        boolean special = s.filed() != null ? s.filed().special() : s.state() == RegistrationRule.State.SPECIAL_PENDING;
        return new EvidenceRule.Product(special || EvidenceRule.anySpecial(mine), fg.isChildCare(), mine);
    }

    static List<EvalMethod> methods(ComplianceClaimLine l) {
        return Arrays.stream(l.getMethods().split(",")).map(EvalMethod::valueOf).toList();
    }

    private List<Row> rows(List<Scope> scopes) {
        if (scopes.isEmpty()) {
            return List.of();
        }
        Facts facts = load(scopes);
        return scopes.stream().map(s -> row(s, facts)).toList();
    }

    private Facts load(List<Scope> scopes) {
        List<Long> fgIds = scopes.stream().map(s -> s.fg().getId()).toList();
        List<ComplianceDoc> found = docs.findByFgItemIdInAndStatusIn(fgIds, List.of(ComplianceDocStatus.APPROVED, ComplianceDocStatus.PENDING)).stream()
                .filter(d -> TYPES.contains(d.getDocType())).toList();
        List<Long> docIds = found.stream().map(ComplianceDoc::getId).toList();
        List<Long> sources = found.stream().map(ComplianceDoc::getSharedFromId).filter(Objects::nonNull).distinct().toList();
        Set<Long> valid = sources.isEmpty() ? Set.of() : docs.findAllById(sources).stream().filter(d -> d.getStatus() == ComplianceDocStatus.APPROVED)
                .map(ComplianceDoc::getId).collect(Collectors.toSet());
        Set<Long> partnerIds = new HashSet<>();
        scopes.forEach(s -> partnerIds.addAll(s.factoryIds()));
        return new Facts(claims.findByFgItemIdInOrderById(fgIds).stream().collect(Collectors.groupingBy(ProductClaim::getFgItemId)),
                found.stream().collect(Collectors.groupingBy(ComplianceDoc::getFgItemId)),
                docIds.isEmpty() ? Map.of() : testLines.findByDocIdInOrderById(docIds).stream().collect(Collectors.groupingBy(ComplianceTestLine::getDocId)),
                docIds.isEmpty() ? Map.of() : claimLines.findByDocIdInOrderById(docIds).stream().collect(Collectors.groupingBy(ComplianceClaimLine::getDocId)),
                valid, partners.findAllById(partnerIds).stream().collect(Collectors.toMap(Partner::getId, Partner::getName)));
    }

    private static Row row(Scope s, Facts facts) {
        List<ProductClaim> mine = facts.claims().getOrDefault(s.fg().getId(), List.of());
        List<Claimed> claimed = mine.stream().map(ProductEvidence::claimed).toList();
        boolean special = s.specialFiling() || EvidenceRule.anySpecial(claimed);
        EvidenceRule.Product p = new EvidenceRule.Product(special, s.fg().isChildCare(), claimed);
        List<ComplianceDoc> all = facts.docs().getOrDefault(s.fg().getId(), List.of());
        List<ComplianceDoc> usable = all.stream().filter(d -> d.getFormulaVersionId().equals(s.version().getId())
                && (d.getSharedFromId() == null || facts.validSources().contains(d.getSharedFromId()))).toList();
        List<Need> needs = new ArrayList<>();
        if (s.factoryIds().isEmpty()) {
            needs.add(test(p, TestCategory.MICRO_CHEM, null, null, usable, all, facts, false));
        } else {
            // 每家生产企业的样品都要做微生物与理化检验，其余的一家做了就行（第三十三条第（一）项 3）
            s.factoryIds().stream().sorted().forEach(f -> needs.add(test(p, TestCategory.MICRO_CHEM, f, facts.partnerNames().get(f), usable, all, facts, false)));
        }
        boolean leaveOnLowPh = "LEAVE_ON".equals(s.fg().getUsageMethod()) && s.fg().getPhMin() != null
                && s.fg().getPhMin().compareTo(new java.math.BigDecimal("3.5")) <= 0;
        needs.add(test(p, TestCategory.TOXICOLOGY, null, null, usable, all, facts, false));
        needs.add(test(p, TestCategory.HUMAN_SAFETY, null, null, usable, all, facts, leaveOnLowPh));
        if (mine.isEmpty()) {
            needs.add(new Need(false, "宣称的功效", State.MISSING, "还没有登记产品宣称哪些功效"));
        }
        if (s.registered() && !s.specialFiling()) {
            List<String> bad = claimed.stream().map(Claimed::claim).filter(EfficacyClaim::isSpecial).map(EfficacyClaim::getLabel).toList();
            if (!bad.isEmpty()) {
                needs.add(new Need(false, "产品类别", State.MISSING, "宣称" + String.join("、", bad) + "的是特殊化妆品，现行的是普通化妆品备案 " + s.filingNo()));
            }
        }
        Set<Long> supporting = new HashSet<>();
        claimed.forEach(c -> needs.add(claim(c, usable, all, facts, supporting)));
        List<String> unpublished = usable.stream().filter(d -> supporting.contains(d.getId()) && d.getSummaryDate() == null).map(ComplianceDoc::getDocNo).toList();
        if (s.registered() && !unpublished.isEmpty()) {
            needs.add(new Need(false, "功效依据摘要", State.MISSING, String.join("、", unpublished) + " 还没有登记摘要公布"));
        }
        return new Row(s.fg().getId(), s.fg().getCode(), s.fg().getName(), s.version().getId(), s.version().getVersionNo(), special, s.filingNo(),
                mine.stream().map(c -> view(c)).toList(), needs);
    }

    private static ClaimView view(ProductClaim c) {
        Claimed x = claimed(c);
        return new ClaimView(c.getClaim(), c.getClaim().getLabel(), c.getDetail(), c.isPhysicalOnly(), c.isHairOnly(), x.exempt(), x.requirement());
    }

    private static Need test(EvidenceRule.Product p, TestCategory category, Long factoryId, String factoryName, List<ComplianceDoc> usable, List<ComplianceDoc> all, Facts facts, boolean leaveOnLowPh) {
        String title = category.getLabel() + (factoryName == null ? "" : "（" + factoryName + "）");
        String problem = null;
        boolean pending = false;
        for (ComplianceDoc d : usable) {
            if (factoryId != null && !factoryId.equals(d.getFactoryId())) {
                continue;
            }
            for (ComplianceTestLine l : facts.tests().getOrDefault(d.getId(), List.of())) {
                if (l.getCategory() != category) {
                    continue;
                }
                String bad = EvidenceRule.testProblem(p, category, l.getOutcome(), l.getLabKind(), l.getWaiverBasis());
                if (d.getStatus() == ComplianceDocStatus.PENDING) {
                    pending = true;
                } else if (bad == null) {
                    return new Need(true, title, State.OK, l.getOutcome().getLabel() + "，" + (l.getReportNo() == null ? d.getDocNo() : "报告 " + l.getReportNo()));
                } else {
                    problem = bad;
                }
            }
        }
        if (pending) {
            return new Need(true, title, State.PENDING, "已登记，待签批");
        }
        if (problem == null && category == TestCategory.HUMAN_SAFETY && !p.special()) {
            if (leaveOnLowPh) {
                return new Need(true, title, State.MISSING, "驻留类且 pH ≤ 3.5，须按检验工作规范开展人体安全性试验并登记");
            }
            return new Need(true, title, State.NA, "普通化妆品按检验工作规范判断，如 pH ≤ 3.5 的驻留类要做；做了的请登记");
        }
        return new Need(true, title, State.MISSING, problem != null ? problem : old(usable, all, d -> facts.tests().getOrDefault(d.getId(), List.of()).stream()
                .anyMatch(l -> l.getCategory() == category)) ? "只有其他配方版本的" : category == TestCategory.MICRO_CHEM ? "没有登记报告" : "没有登记报告，也没有登记免于提交的依据");
    }

    private static Need claim(Claimed c, List<ComplianceDoc> usable, List<ComplianceDoc> all, Facts facts, Set<Long> supporting) {
        String title = c.claim().getLabel();
        if (c.exempt()) {
            return new Need(false, title, State.NA, c.requirement());
        }
        String problem = null;
        String ok = null;
        boolean pending = false;
        for (ComplianceDoc d : usable) {
            for (ComplianceClaimLine l : facts.efficacy().getOrDefault(d.getId(), List.of())) {
                if (l.getClaim() != c.claim()) {
                    continue;
                }
                List<EvalMethod> methods = methods(l);
                String bad = EvidenceRule.claimProblem(c, methods, l.getLabKind(), l.getMethodSource());
                if (d.getStatus() == ComplianceDocStatus.PENDING) {
                    pending = true;
                } else if (bad == null) {
                    supporting.add(d.getId());
                    ok = methods.stream().map(EvalMethod::getLabel).collect(Collectors.joining("、")) + "，" + d.getDocNo();
                } else {
                    problem = bad;
                }
            }
        }
        if (ok != null) {
            return new Need(false, title, State.OK, ok);
        }
        if (pending) {
            return new Need(false, title, State.PENDING, "已登记，待签批");
        }
        return new Need(false, title, State.MISSING, problem != null ? problem : (old(usable, all, d -> facts.efficacy().getOrDefault(d.getId(), List.of()).stream()
                .anyMatch(l -> l.getClaim() == c.claim())) ? "只有其他配方版本的。" : "没有登记依据。") + c.requirement());
    }

    private static boolean old(Collection<ComplianceDoc> usable, Collection<ComplianceDoc> all, java.util.function.Predicate<ComplianceDoc> has) {
        return all.stream().filter(d -> !usable.contains(d) && d.getSharedFromId() == null).anyMatch(has);
    }
}
