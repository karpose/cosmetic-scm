package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ComplianceDocStatus;
import com.cosmetic.scm.domain.ComplianceDocType;
import com.cosmetic.scm.domain.EfficacyClaim;
import com.cosmetic.scm.domain.EvalMethod;
import com.cosmetic.scm.domain.LabKind;
import com.cosmetic.scm.domain.MethodSource;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.TestCategory;
import com.cosmetic.scm.domain.TestOutcome;
import com.cosmetic.scm.domain.WaiverBasis;
import com.cosmetic.scm.domain.rules.EvidenceRule;
import com.cosmetic.scm.domain.rules.EvidenceRule.Claimed;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

/** 检验报告和功效宣称依据里逐项登记的内容。由 ComplianceService 在它的事务里调用。 */
@Component
@RequiredArgsConstructor
public class EvidenceLines {

    private final ComplianceTestLineRepository tests;
    private final ComplianceClaimLineRepository claims;
    private final ComplianceDocRepository docs;
    private final PartnerRepository partners;
    private final ProductEvidence evidence;
    private final TimeProvider time;

    public record TestReq(@NotNull(message = "请选择检验类别") TestCategory category, TestOutcome outcome, LabKind labKind, @Size(max = 100) String labName,
                          @Size(max = 60) String reportNo, LocalDate reportDate, WaiverBasis waiverBasis, @Size(max = 500) String content) {
    }

    public record EvalReq(@NotNull(message = "请选择宣称的功效") EfficacyClaim claim, List<@NotNull EvalMethod> methods, LabKind labKind, @Size(max = 100) String labName,
                          MethodSource methodSource, @Size(max = 60) String reportNo, @Size(max = 500) String result) {
    }

    /** sharedFromId 不为空时，选中的检验或宣称照代表产品那份资料抄过来，其余字段不用填。 */
    public record EvidenceReq(Long factoryId, @Size(max = 60) String sampleLot, @Valid @Size(max = 3) List<@NotNull TestReq> tests,
                              @Valid @Size(max = 40) List<@NotNull EvalReq> evals, Long sharedFromId, @Size(max = 500) String shareNote) {
    }

    public record TestView(TestCategory category, String categoryLabel, TestOutcome outcome, String outcomeLabel, String labKindLabel, String labName,
                           String reportNo, LocalDate reportDate, String waiverLabel, String waiverBasis, String content) {
    }

    public record EvalView(EfficacyClaim claim, String claimLabel, String methods, String labKindLabel, String labName, String sourceLabel, String reportNo, String result) {
    }

    private static boolean structured(ComplianceDocType type) {
        return type == ComplianceDocType.TEST_REPORT || type == ComplianceDocType.EFFICACY;
    }

    /** 登记前核对并填好资料上的字段；行要等资料有了 id 再存。*/
    Lines prepare(ComplianceDoc d, Item fg, EvidenceReq req) {
        if (!structured(d.getDocType())) {
            return new Lines(List.of(), List.of());
        }
        if (req == null) {
            throw new BizException(d.getDocType() == ComplianceDocType.TEST_REPORT ? "请填写检验报告包括哪几类检验" : "请选择这份资料支持哪几项宣称");
        }
        ComplianceDoc source = req.sharedFromId() == null ? null : requireSource(d, req);
        EvidenceRule.Product product = evidence.product(fg);
        Lines lines = d.getDocType() == ComplianceDocType.TEST_REPORT ? new Lines(prepareTests(d, req, source), List.of()) : new Lines(List.of(), prepareEvals(req, source, product));
        String bad = problem(product, lines, false);
        if (bad != null) {
            throw new BizException(bad);
        }
        return lines;
    }

    record Lines(List<ComplianceTestLine> tests, List<ComplianceClaimLine> evals) {
        String describe() {
            return tests.isEmpty() ? evals.stream().map(l -> l.getClaim().getLabel()).collect(Collectors.joining("、"))
                    : tests.stream().map(l -> l.getCategory().getLabel() + l.getOutcome().getLabel()).collect(Collectors.joining("、"));
        }
    }

    void save(Long docId, Lines lines) {
        lines.tests().forEach(l -> l.setDocId(docId));
        lines.evals().forEach(l -> l.setDocId(docId));
        tests.saveAll(lines.tests());
        claims.saveAll(lines.evals());
    }

    /** 签批前再核对：登记以后宣称、注册类别可能变了，代表产品的资料也可能作废了；不合格的报告只留档，不能签批。 */
    void requireApprovable(ComplianceDoc d, Item fg) {
        if (!structured(d.getDocType())) {
            return;
        }
        Lines lines = new Lines(tests.findByDocIdInOrderById(List.of(d.getId())), claims.findByDocIdInOrderById(List.of(d.getId())));
        if (lines.tests().isEmpty() && lines.evals().isEmpty()) {
            throw new BizException("这份" + d.getDocType().getLabel() + "是以前登记的，没有逐项内容，请退回后重新登记");
        }
        if (d.getSharedFromId() != null && docs.findById(d.getSharedFromId()).filter(s -> s.getStatus() == ComplianceDocStatus.APPROVED).isEmpty()) {
            throw new BizException("共用的代表产品资料已经作废，不能签批。请退回后重新登记");
        }
        String bad = problem(evidence.product(fg), lines, true);
        if (bad != null) {
            throw new BizException(bad + "，不能签批");
        }
    }

    /** 共用配方体系近似产品的报告：代表产品那份要已签批，而且是它自己做的，不能一层层共用。 */
    private ComplianceDoc requireSource(ComplianceDoc d, EvidenceReq req) {
        ComplianceDoc s = docs.findById(req.sharedFromId()).orElseThrow(() -> BizException.notFound("代表产品的资料"));
        if (s.getDocType() != d.getDocType() || s.getFgItemId().equals(d.getFgItemId())) {
            throw new BizException("请选择另一个产品的" + d.getDocType().getLabel());
        }
        if (s.getStatus() != ComplianceDocStatus.APPROVED || s.getSharedFromId() != null) {
            throw new BizException("只能共用代表产品自己做的、已签批的资料");
        }
        String note = blank(req.shareNote());
        if (note == null) {
            throw new BizException("请写明配方体系为什么近似，以及共用报告为什么科学合理");
        }
        d.setSharedFromId(s.getId());
        d.setShareNote(note);
        return s;
    }

    private List<ComplianceTestLine> prepareTests(ComplianceDoc d, EvidenceReq req, ComplianceDoc source) {
        List<TestReq> list = req.tests() == null ? List.of() : req.tests();
        if (list.isEmpty()) {
            throw new BizException("请填写检验报告包括哪几类检验");
        }
        if (list.stream().map(TestReq::category).distinct().count() != list.size()) {
            throw new BizException("同一类检验只填一行");
        }
        if (source != null) {
            d.setFactoryId(source.getFactoryId());
            d.setSampleLot(source.getSampleLot());
            Map<TestCategory, ComplianceTestLine> of = tests.findByDocIdInOrderById(List.of(source.getId())).stream()
                    .filter(l -> l.getOutcome() == TestOutcome.PASS).collect(Collectors.toMap(ComplianceTestLine::getCategory, l -> l));
            return list.stream().map(r -> copy(of.get(r.category()), r.category())).toList();
        }
        // 只登记免于提交的，没有受检样品
        if (list.stream().anyMatch(r -> r.outcome() != TestOutcome.WAIVED)) {
            Partner factory = req.factoryId() == null ? null : partners.findById(req.factoryId()).orElse(null);
            if (factory == null || factory.getKind() != PartnerKind.OEM && factory.getKind() != PartnerKind.OWN_FACTORY) {
                throw new BizException("请选择受检样品是哪家生产企业生产的");
            }
            d.setFactoryId(factory.getId());
            d.setSampleLot(required(req.sampleLot(), "请填写受检样品的批号"));
        }
        return list.stream().map(this::testLine).toList();
    }

    private ComplianceTestLine testLine(TestReq r) {
        String name = r.category().getLabel();
        ComplianceTestLine l = new ComplianceTestLine();
        l.setCategory(r.category());
        l.setOutcome(required(r.outcome(), "请选择" + name + "的结果"));
        if (r.outcome() == TestOutcome.WAIVED) {
            l.setWaiverBasis(required(r.waiverBasis(), "请选择" + name + "免于提交的依据"));
            l.setContent(required(r.content(), "请写明" + name + "为什么符合免于提交的条件"));
            return l;
        }
        l.setLabKind(required(r.labKind(), "请选择" + name + "由谁做的"));
        l.setLabName(required(r.labName(), "请填写" + name + "的检验机构名称"));
        l.setReportNo(required(r.reportNo(), "请填写" + name + "的报告编号"));
        l.setReportDate(required(r.reportDate(), "请选择" + name + "的报告日期"));
        if (r.reportDate().isAfter(time.today())) {
            throw new BizException(name + "的报告日期不能晚于今天");
        }
        l.setContent(blank(r.content()));
        return l;
    }

    private static ComplianceTestLine copy(ComplianceTestLine s, TestCategory category) {
        if (s == null) {
            throw new BizException("代表产品的资料里没有合格的" + category.getLabel());
        }
        ComplianceTestLine l = new ComplianceTestLine();
        l.setCategory(s.getCategory());
        l.setOutcome(s.getOutcome());
        l.setLabKind(s.getLabKind());
        l.setLabName(s.getLabName());
        l.setReportNo(s.getReportNo());
        l.setReportDate(s.getReportDate());
        l.setContent(s.getContent());
        return l;
    }

    private List<ComplianceClaimLine> prepareEvals(EvidenceReq req, ComplianceDoc source, EvidenceRule.Product product) {
        List<EvalReq> list = req.evals() == null ? List.of() : req.evals();
        if (list.isEmpty()) {
            throw new BizException("请选择这份资料支持哪几项宣称");
        }
        if (list.stream().map(EvalReq::claim).distinct().count() != list.size()) {
            throw new BizException("同一项宣称只填一行");
        }
        List<EfficacyClaim> declared = product.claims().stream().map(Claimed::claim).toList();
        List<String> unknown = list.stream().map(EvalReq::claim).filter(c -> !declared.contains(c)).map(EfficacyClaim::getLabel).toList();
        if (!unknown.isEmpty()) {
            throw new BizException("产品没有登记宣称" + String.join("、", unknown) + "，请先登记产品宣称的功效");
        }
        Map<EfficacyClaim, ComplianceClaimLine> of = source == null ? Map.of() : claims.findByDocIdInOrderById(List.of(source.getId())).stream()
                .collect(Collectors.toMap(ComplianceClaimLine::getClaim, l -> l));
        List<ComplianceClaimLine> out = new ArrayList<>();
        for (EvalReq r : list) {
            String name = r.claim().getLabel();
            ComplianceClaimLine l = new ComplianceClaimLine();
            l.setClaim(r.claim());
            if (source != null) {
                ComplianceClaimLine s = of.get(r.claim());
                if (s == null) {
                    throw new BizException("代表产品的资料里没有" + name + "的评价");
                }
                l.setMethods(s.getMethods());
                l.setLabKind(s.getLabKind());
                l.setLabName(s.getLabName());
                l.setMethodSource(s.getMethodSource());
                l.setReportNo(s.getReportNo());
                l.setResult(s.getResult());
            } else {
                if (r.methods() == null || r.methods().isEmpty()) {
                    throw new BizException("请选择" + name + "的评价方式");
                }
                l.setMethods(r.methods().stream().distinct().sorted().map(Enum::name).collect(Collectors.joining(",")));
                l.setLabKind(required(r.labKind(), "请选择" + name + "由谁评价"));
                l.setLabName(required(r.labName(), "请填写" + name + "的评价机构名称"));
                l.setMethodSource(required(r.methodSource(), "请选择" + name + "试验方法的来源"));
                l.setReportNo(blank(r.reportNo()));
                l.setResult(required(r.result(), "请写明" + name + "的评价结果和结论"));
            }
            out.add(l);
        }
        return out;
    }

    /** 不合格的检验可以登记留档，签批时才拦。 */
    private static String problem(EvidenceRule.Product p, Lines lines, boolean approving) {
        for (ComplianceTestLine l : lines.tests()) {
            String bad = !approving && l.getOutcome() == TestOutcome.FAIL ? null
                    : EvidenceRule.testProblem(p, l.getCategory(), l.getOutcome(), l.getLabKind(), l.getWaiverBasis());
            if (bad != null) {
                return bad;
            }
        }
        for (ComplianceClaimLine l : lines.evals()) {
            Claimed c = p.claims().stream().filter(x -> x.claim() == l.getClaim()).findFirst().orElse(null);
            String bad = c == null ? "产品已经不宣称" + l.getClaim().getLabel() : EvidenceRule.claimProblem(c, ProductEvidence.methods(l), l.getLabKind(), l.getMethodSource());
            if (bad != null) {
                return bad;
            }
        }
        return null;
    }

    Map<Long, List<TestView>> testsOf(Collection<Long> docIds) {
        return tests.findByDocIdInOrderById(docIds).stream().collect(Collectors.groupingBy(ComplianceTestLine::getDocId, Collectors.mapping(
                l -> new TestView(l.getCategory(), l.getCategory().getLabel(), l.getOutcome(), l.getOutcome().getLabel(), l.getLabKind() == null ? null : l.getLabKind().getLabel(),
                        l.getLabName(), l.getReportNo(), l.getReportDate(), l.getWaiverBasis() == null ? null : l.getWaiverBasis().getLabel(),
                        l.getWaiverBasis() == null ? null : l.getWaiverBasis().getBasis(), l.getContent()), Collectors.toList())));
    }

    Map<Long, List<EvalView>> evalsOf(Collection<Long> docIds) {
        return claims.findByDocIdInOrderById(docIds).stream().collect(Collectors.groupingBy(ComplianceClaimLine::getDocId, Collectors.mapping(
                l -> new EvalView(l.getClaim(), l.getClaim().getLabel(), ProductEvidence.methods(l).stream().map(EvalMethod::getLabel).collect(Collectors.joining("、")),
                        l.getLabKind().getLabel(), l.getLabName(), l.getMethodSource().getLabel(), l.getReportNo(), l.getResult()), Collectors.toList())));
    }

    Map<Long, String> factoryNames(Collection<ComplianceDoc> list) {
        return partners.findAllById(list.stream().map(ComplianceDoc::getFactoryId).filter(Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(Partner::getId, Partner::getName));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String required(String s, String message) {
        String v = blank(s);
        if (v == null) {
            throw new BizException(message);
        }
        return v;
    }

    private static <T> T required(T v, String message) {
        if (v == null) {
            throw new BizException(message);
        }
        return v;
    }
}
