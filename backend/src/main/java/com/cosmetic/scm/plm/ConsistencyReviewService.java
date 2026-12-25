package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ConsistencyItem;
import com.cosmetic.scm.domain.ConsistencyKind;
import com.cosmetic.scm.domain.ConsistencyStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.SpecStatus;
import com.cosmetic.scm.domain.rules.ConsistencyRule;
import com.cosmetic.scm.domain.rules.ConsistencyRule.Basis;
import com.cosmetic.scm.domain.rules.ConsistencyRule.State;
import com.cosmetic.scm.domain.rules.LabelMakerRule;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.plm.ConsistencyChecks.Pair;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.qms.Deviation;
import com.cosmetic.scm.qms.DeviationRepository;
import com.cosmetic.scm.qms.DeviationService;
import com.cosmetic.scm.quality.QualitySpecRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.security.SignatureService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 生产一致性审核（主体责任规定第十七条）：成品在一家生产方首次生产前，质量安全负责人对照注册备案资料审核配方、工艺、标签，之后定期回顾。
 * 送审时记下当时的配方、备案和设计稿，变了要重新审核。不一致的必须写风险控制措施，并生成重大偏差。
 */
@Service
@RequiredArgsConstructor
public class ConsistencyReviewService {

    private final ProductStandards productStandards;
    private final ConsistencyReviewRepository reviews;
    private final ConsistencyReviewLineRepository lines;
    private final ConsistencyChecks checks;
    private final ItemRepository items;
    private final MfgOrderRepository orders;
    private final ProductFilingRepository filings;
    private final FormulaVersionRepository versions;
    private final LabelArtworkRepository artworks;
    private final LabelChecks labelChecks;
    private final QualitySpecRepository specs;
    private final DeviationRepository deviationRepo;
    private final DeviationService deviations;
    private final MasterLookup lookup;
    private final DocNoService docNo;
    private final SignatureService signature;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record CreateReq(@NotNull(message = "请选择成品") Long fgItemId, @NotNull(message = "请选择生产方") Long factoryId,
                            @NotBlank(message = "请写明对照的工艺规程名称、编号和版本") @Size(max = 500) String processBasis,
                            @Size(max = 500) String note) {
    }

    public record ItemReq(@NotNull ConsistencyItem item, @NotNull(message = "请逐项选择审核结果") Boolean conform, @Size(max = 300) String note) {
    }

    public record ReviewReq(@NotNull(message = "请逐项审核") List<@Valid @NotNull ItemReq> items, @Size(max = 500) String conclusion,
                            @Size(max = 1000) String measures, @NotBlank(message = "请输入签批密码") String password) {
    }

    public record WithdrawReq(@NotBlank(message = "请填写撤回原因") @Size(max = 300) String reason) {
    }

    public record ItemView(ConsistencyItem item, String itemLabel, boolean conform, String note) {
    }

    /** 审核时系统里能查到的情况，只供参考，不替代审核人判断。 */
    public record Fact(ConsistencyItem item, String itemLabel, String point, boolean ok, String detail) {
    }

    public record ReviewView(Long id, String reviewNo, ConsistencyKind kind, String kindLabel, Long fgItemId, String fgCode, String fgName, String filingNo,
                             Integer formulaVersionNo, String artworks, Long factoryId, String factoryName, String factoryAddress, String factoryLicense,
                             String processBasis, String note, ConsistencyStatus status, String statusLabel, String createdBy, LocalDateTime createdAt,
                             String conclusion, String measures, String deviationNo, String reviewedBy, LocalDateTime reviewedAt,
                             String withdrawReason, String withdrawnBy, LocalDateTime withdrawnAt, List<ItemView> items) {
    }

    /** 一个成品在一家生产方的现状。pendingNo：正在审核的单号。 */
    public record PairView(Long fgItemId, String fgCode, String fgName, Long factoryId, String factoryName, State state, String stateLabel, String detail,
                           String lastReviewNo, LocalDate lastOn, LocalDate dueOn, LocalDate firstIssuedOn, long openOrders, String pendingNo) {
    }

    public record Ledger(int intervalMonths, List<PairView> pairs, List<ReviewView> reviews) {
    }

    /** 各项都一致的审核（示例数据用）。 */
    public static ReviewReq allConform(String conclusion, String password) {
        return new ReviewReq(java.util.Arrays.stream(ConsistencyItem.values()).map(i -> new ItemReq(i, true, null)).toList(), conclusion, null, password);
    }

    @Transactional(readOnly = true)
    public Ledger ledger() {
        return new Ledger(checks.intervalMonths(), pairs(), views(reviews.findTop300ByOrderByIdDesc()));
    }

    @Transactional(readOnly = true)
    public List<ReviewView> listAll() {
        return views(reviews.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<ReviewView> pending() {
        return views(reviews.findByStatusOrderById(ConsistencyStatus.PENDING));
    }

    /** 下过生产单或审核过的组合，要处理的在前。 */
    @Transactional(readOnly = true)
    public List<PairView> pairs() {
        Map<Pair, MfgOrderRepository.ProductionPair> made = new HashMap<>();
        orders.summarizeProduction().forEach(x -> made.put(new Pair(x.getFgItemId(), x.getFactoryId()), x));
        Map<Pair, String> open = new HashMap<>();
        reviews.findByStatusOrderById(ConsistencyStatus.PENDING).forEach(r -> open.put(new Pair(r.getFgItemId(), r.getFactoryId()), r.getReviewNo()));
        Set<Pair> all = new HashSet<>(made.keySet());
        all.addAll(open.keySet());
        reviews.latestConcluded().forEach(r -> all.add(new Pair(r.getFgItemId(), r.getFactoryId())));
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Pair, ConsistencyChecks.Status> status = checks.statuses(all);
        return all.stream().map(p -> {
            Item fg = im.get(p.fgItemId());
            Partner f = pm.get(p.factoryId());
            ConsistencyChecks.Status s = status.get(p);
            var m = made.get(p);
            LocalDate last = s.last() == null ? null : s.last().getReviewedAt().toLocalDate();
            String detail = switch (s.state()) {
                case CHANGED -> String.join("、", s.changes()) + "在审核后变了";
                case DUE -> "超过 " + checks.intervalMonths() + " 个月没有回顾";
                case NONE -> m != null && m.getFirstIssuedAt() != null ? "已经投产，没有审核记录" : "首次生产前要审核";
                case FAILED -> "纠正后重新审核，之前不能发料";
                case OK -> null;
            };
            return new PairView(p.fgItemId(), fg.getCode(), fg.getName(), p.factoryId(), f.getName(), s.state(), s.state().getLabel(), detail,
                    s.last() == null ? null : s.last().getReviewNo(), last, s.dueOn(),
                    m == null || m.getFirstIssuedAt() == null ? null : m.getFirstIssuedAt().toLocalDate(), m == null ? 0 : m.getOpenCount(), open.get(p));
        }).sorted(Comparator.comparing((PairView v) -> v.openOrders() == 0).thenComparing(Comparator.comparing(PairView::state).reversed())
                .thenComparing(PairView::fgCode).thenComparing(PairView::factoryName)).toList();
    }

    @Transactional(readOnly = true)
    public List<Fact> facts(Long id) {
        ConsistencyReview r = reviews.findById(id).orElseThrow(() -> BizException.notFound("生产一致性审核"));
        Item fg = lookup.item(r.getFgItemId());
        Partner f = lookup.partner(r.getFactoryId());
        ProductFiling filing = filings.findById(r.getFilingId()).orElseThrow();
        FormulaVersion v = versions.findById(r.getFormulaVersionId()).orElseThrow();
        List<Fact> out = new ArrayList<>();
        String filed = filing.getFormulaVersionId() == null ? "备案记录没有对应配方版本，请对照备案资料"
                : "最近一次备案对应 V" + versions.findById(filing.getFormulaVersionId()).orElseThrow().getVersionNo();
        out.add(fact(ConsistencyItem.FORMULA, v.productVersionId().equals(filing.getFormulaVersionId()), "生效配方 V" + v.getVersionNo() + "；" + filed));
        out.add(fact(ConsistencyItem.PROCESS, true, "送审时写明的工艺依据：" + r.getProcessBasis()));
        LabelMakerRule.Result label = labelChecks.forFactory(fg.getId(), f);
        out.add(fact(ConsistencyItem.LABEL, label.status() == LabelMakerRule.Status.OK,
                (r.getArtworkIds() == null ? "没有批准过的标签设计稿" : artworkText(List.of(r)).get(r.getId()) + "；" + label.status().getLabel())
                        + (label.details().isEmpty() ? "" : "（" + String.join("；", label.details()) + "）")));
        var spec = specs.findFirstByItemIdAndStatus(fg.getId(), SpecStatus.EFFECTIVE);
        ProductStandards.Row standard = productStandards.of(fg);
        out.add(fact(ConsistencyItem.STANDARD, spec.isPresent() && standard != null && standard.ok(), "执行的标准：" + (standard == null ? "先要有生效配方" : standard.describe())
                + "；" + spec.map(x -> "质量标准第 " + x.getVersionNo() + " 版生效").orElse("没有生效的质量标准")));
        out.add(fact(ConsistencyItem.MAKER, r.getFactoryAddress() != null && r.getFactoryLicense() != null, r.getFactoryName() + "，地址 "
                + Objects.requireNonNullElse(r.getFactoryAddress(), "没有登记") + "，生产许可证 " + Objects.requireNonNullElse(r.getFactoryLicense(), "没有登记")));
        return out;
    }

    private static Fact fact(ConsistencyItem item, boolean ok, String detail) {
        return new Fact(item, item.getLabel(), item.getPoint(), ok, detail);
    }

    /** 同一成品、同一生产方同时只能有一份待审核，先锁成品再查重。 */
    @LocksFirst
    @Transactional
    public ReviewView create(CreateReq req) {
        Item fg = items.lockById(req.fgItemId()).orElseThrow(() -> BizException.notFound("成品"));
        if (fg.getItemType() != ItemType.FG) {
            throw new BizException(fg.getName() + " 不是成品");
        }
        Partner f = lookup.partner(req.factoryId());
        if (f.getKind() != PartnerKind.OEM && f.getKind() != PartnerKind.OWN_FACTORY) {
            throw new BizException(f.getName() + " 不是生产方，请选择受托生产企业或自有工厂");
        }
        Basis b = checks.basis(fg.getId());
        if (b.filingId() == null) {
            throw new BizException(fg.getName() + " 没有已完成的注册或备案，没有可对照的资料。请先在“备案登记”完成");
        }
        if (b.formulaVersionId() == null) {
            throw new BizException(fg.getName() + " 没有生效的配方，不能送审");
        }
        if (reviews.existsByFgItemIdAndFactoryIdAndStatus(fg.getId(), f.getId(), ConsistencyStatus.PENDING)) {
            throw new BizException(fg.getName() + " 在 " + f.getName() + " 已经有一份待审核的生产一致性审核");
        }
        boolean started = orders.existsByProductIdAndFactoryIdAndStatusIn(fg.getId(), f.getId(), EnumSet.of(MoStatus.ISSUED, MoStatus.COMPLETED, MoStatus.SCRAPPED));
        ConsistencyReview r = new ConsistencyReview();
        r.setReviewNo(docNo.next("YZ", time.today()));
        r.setKind(started ? ConsistencyKind.PERIODIC : ConsistencyKind.FIRST);
        r.setFgItemId(fg.getId());
        r.setFactoryId(f.getId());
        r.setFilingId(b.filingId());
        r.setFilingNo(filings.findById(b.filingId()).orElseThrow().getFilingNo());
        r.setFormulaVersionId(b.formulaVersionId());
        r.setArtworkIds(b.artworkIds().isEmpty() ? null : b.artworkIds().stream().sorted().map(String::valueOf).collect(Collectors.joining(",")));
        r.setFactoryName(f.getName());
        r.setFactoryAddress(FilingReviews.blank(f.getAddress()));
        r.setFactoryLicense(FilingReviews.blank(f.getLicenseNo()));
        r.setProcessBasis(req.processBasis().trim());
        r.setNote(FilingReviews.blank(req.note()));
        r.setStatus(ConsistencyStatus.PENDING);
        r.setCreatedBy(currentUser.usernameOrSystem());
        r.setCreatedAt(time.now());
        r.setOpenKey(fg.getId() + "/" + f.getId());
        reviews.save(r);
        audit.log("生产一致性审核送审", r.getReviewNo(), fg.getName() + "，" + f.getName() + "，" + r.getKind().getLabel() + "，工艺依据：" + r.getProcessBasis());
        return view(r);
    }

    @LocksFirst
    @Transactional
    public ReviewView review(Long id, ReviewReq req) {
        ConsistencyReview r = requirePending(id, "审核");
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(r.getCreatedBy())) {
            throw new BizException("审核人不能是送审的人");
        }
        List<String> changed = ConsistencyRule.changes(ConsistencyChecks.basisOf(r), checks.basis(r.getFgItemId()));
        if (!changed.isEmpty()) {
            throw new BizException("送审后" + String.join("、", changed) + "变了，请撤回后重新送审");
        }
        Map<ConsistencyItem, ItemReq> byItem = new EnumMap<>(ConsistencyItem.class);
        for (ItemReq i : req.items()) {
            if (byItem.put(i.item(), i) != null) {
                throw new BizException("审核项目重复：" + i.item().getLabel());
            }
            if (!i.conform() && FilingReviews.blank(i.note()) == null) {
                throw new BizException("请写明" + i.item().getLabel() + "哪里不一致");
            }
        }
        List<String> missing = java.util.Arrays.stream(ConsistencyItem.values()).filter(i -> !byItem.containsKey(i)).map(ConsistencyItem::getLabel).toList();
        if (!missing.isEmpty()) {
            throw new BizException("还有项目没审核：" + String.join("、", missing));
        }
        String problems = byItem.values().stream().filter(i -> !i.conform()).map(i -> i.item().getLabel() + "：" + i.note().trim()).collect(Collectors.joining("；"));
        boolean passed = problems.isEmpty();
        String measures = passed ? null : FilingReviews.blank(req.measures());
        if (!passed && measures == null) {
            throw new BizException("有不一致的内容，请写明已经采取的风险控制措施");
        }
        Item fg = lookup.item(r.getFgItemId());
        LocalDateTime now = time.now();
        r.setStatus(passed ? ConsistencyStatus.PASSED : ConsistencyStatus.FAILED);
        r.setConclusion(FilingReviews.blank(req.conclusion()));
        r.setMeasures(measures);
        r.setReviewedBy(signer.getUsername());
        r.setReviewedAt(now);
        r.setOpenKey(null);
        if (!passed) {
            Deviation d = deviations.createForConsistency(r.getReviewNo(), now.toLocalDate(), fg.getCode() + " 生产与注册备案资料不一致",
                    "生产方：" + r.getFactoryName() + "。\n不一致：" + problems + "。\n已采取的措施：" + measures);
            r.setDeviationId(d.getId());
        }
        reviews.save(r);
        lines.saveAll(java.util.Arrays.stream(ConsistencyItem.values()).map(i -> {
            ConsistencyReviewLine l = new ConsistencyReviewLine();
            l.setReviewId(r.getId());
            l.setItem(i);
            l.setConform(byItem.get(i).conform());
            l.setNote(FilingReviews.blank(byItem.get(i).note()));
            return l;
        }).toList());
        audit.log(passed ? "生产一致性审核通过" : "生产一致性审核不一致", r.getReviewNo(), fg.getName() + "，" + r.getFactoryName() + (passed ? "" : "，" + problems + "，措施：" + measures),
                r.getConclusion());
        return view(r);
    }

    @LocksFirst
    @Transactional
    public ReviewView withdraw(Long id, WithdrawReq req) {
        ConsistencyReview r = requirePending(id, "撤回");
        AppUser me = currentUser.get();
        if (!me.getUsername().equals(r.getCreatedBy()) && !me.hasRole(Role.QA) && !me.hasRole(Role.QSO)) {
            throw new BizException("只有送审人或质量人员能撤回");
        }
        r.setStatus(ConsistencyStatus.WITHDRAWN);
        r.setWithdrawReason(req.reason().trim());
        r.setWithdrawnBy(me.getUsername());
        r.setWithdrawnAt(time.now());
        r.setOpenKey(null);
        reviews.save(r);
        audit.log("撤回生产一致性审核", r.getReviewNo(), lookup.item(r.getFgItemId()).getName() + "，" + r.getFactoryName(), r.getWithdrawReason());
        return view(r);
    }

    private ConsistencyReview requirePending(Long id, String action) {
        ConsistencyReview r = reviews.lockById(id).orElseThrow(() -> BizException.notFound("生产一致性审核"));
        if (r.getStatus() != ConsistencyStatus.PENDING) {
            throw new BizException(r.getReviewNo() + " 当前为" + r.getStatus().getLabel() + "，不能" + action);
        }
        return r;
    }

    private ReviewView view(ConsistencyReview r) {
        return views(List.of(r)).get(0);
    }

    private Map<Long, String> artworkText(Collection<ConsistencyReview> list) {
        Map<Long, LabelArtwork> byId = artworks.findAllById(list.stream().flatMap(r -> ConsistencyChecks.artworkIds(r).stream()).distinct().toList()).stream()
                .collect(Collectors.toMap(LabelArtwork::getId, a -> a));
        Map<Long, String> out = new HashMap<>();
        list.stream().filter(r -> r.getArtworkIds() != null).forEach(r -> out.put(r.getId(), ConsistencyChecks.artworkIds(r).stream().map(byId::get)
                .map(a -> a.getArtworkNo() + " 第 " + a.getVersionNo() + " 版").collect(Collectors.joining("、"))));
        return out;
    }

    private List<ReviewView> views(List<ConsistencyReview> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, String> art = artworkText(list);
        Map<Long, Integer> versionNo = versions.findAllById(list.stream().map(ConsistencyReview::getFormulaVersionId).distinct().toList()).stream()
                .collect(Collectors.toMap(FormulaVersion::getId, FormulaVersion::getVersionNo));
        Map<Long, String> dev = deviationRepo.findAllById(list.stream().map(ConsistencyReview::getDeviationId).filter(Objects::nonNull).toList()).stream()
                .collect(Collectors.toMap(Deviation::getId, Deviation::getDeviationNo));
        Map<Long, List<ItemView>> byReview = lines.findByReviewIdInOrderById(list.stream().map(ConsistencyReview::getId).toList()).stream()
                .collect(Collectors.groupingBy(ConsistencyReviewLine::getReviewId,
                        Collectors.mapping(l -> new ItemView(l.getItem(), l.getItem().getLabel(), l.isConform(), l.getNote()), Collectors.toList())));
        return list.stream().map(r -> {
            Item fg = im.get(r.getFgItemId());
            return new ReviewView(r.getId(), r.getReviewNo(), r.getKind(), r.getKind().getLabel(), r.getFgItemId(), fg.getCode(), fg.getName(), r.getFilingNo(),
                    versionNo.get(r.getFormulaVersionId()), art.get(r.getId()), r.getFactoryId(), r.getFactoryName(), r.getFactoryAddress(), r.getFactoryLicense(),
                    r.getProcessBasis(), r.getNote(), r.getStatus(), r.getStatus().getLabel(), r.getCreatedBy(), r.getCreatedAt(), r.getConclusion(), r.getMeasures(),
                    r.getDeviationId() == null ? null : dev.get(r.getDeviationId()), r.getReviewedBy(), r.getReviewedAt(),
                    r.getWithdrawReason(), r.getWithdrawnBy(), r.getWithdrawnAt(), byReview.getOrDefault(r.getId(), List.of()));
        }).toList();
    }
}
