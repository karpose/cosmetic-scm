package com.cosmetic.scm.production;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ComplianceDocStatus;
import com.cosmetic.scm.domain.FormulaStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.OemChangeStatus;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.rules.ConsistencyRule;
import com.cosmetic.scm.domain.rules.ContractCoverage;
import com.cosmetic.scm.domain.rules.LabelMakerRule;
import com.cosmetic.scm.domain.rules.OemQsoRule;
import com.cosmetic.scm.domain.rules.SupervisionRule;
import com.cosmetic.scm.domain.rules.SupplySpecRule;
import com.cosmetic.scm.master.BomLineRepository;
import com.cosmetic.scm.master.BomRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.oemcontract.OemContract;
import com.cosmetic.scm.oemcontract.OemContractProductRepository;
import com.cosmetic.scm.oemcontract.OemContractRepository;
import com.cosmetic.scm.oemcontract.OemContractTerms;
import com.cosmetic.scm.oemqso.OemQsoRepository;
import com.cosmetic.scm.oemqso.OemQsoTerms;
import com.cosmetic.scm.oemsupervision.OemChangeRepository;
import com.cosmetic.scm.oemsupervision.OemSupervisionRepository;
import com.cosmetic.scm.oemsupervision.OemSupervisionService;
import com.cosmetic.scm.oemsupply.OemSpecAckRepository;
import com.cosmetic.scm.oemsupply.SuppliedMaterials;
import com.cosmetic.scm.plm.ComplianceDoc;
import com.cosmetic.scm.plm.ComplianceDocRepository;
import com.cosmetic.scm.plm.ComplianceService;
import com.cosmetic.scm.plm.ConsistencyChecks;
import com.cosmetic.scm.plm.FormulaLineRepository;
import com.cosmetic.scm.plm.FormulaVersion;
import com.cosmetic.scm.plm.FormulaVersionRepository;
import com.cosmetic.scm.plm.LabelChecks;
import com.cosmetic.scm.plm.ProductFilingRepository;
import com.cosmetic.scm.plm.FilingFactories;
import com.cosmetic.scm.plm.FilingFactoryRepository;
import com.cosmetic.scm.plm.ProductRegistrations;
import com.cosmetic.scm.quality.FactoryTests;
import com.cosmetic.scm.quality.QualitySpecRepository;
import com.cosmetic.scm.recall.RecallRepository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 投产准备：把下生产单、首次发料、上市放行各处会核对的前提放在一起，下单时就能看到后面还会卡在哪里。
 * 只读，不另存结果，也不改变各处原有的拦截：真正拦不拦仍由 {@link ProductionService} 和上市放行判断，这里照同样的规则和开关说明。
 * 只依赖仓库接口和各模块的静态判断、核对组件，不注入业务服务。
 */
@Component
@RequiredArgsConstructor
public class OrderReadiness {

    private final com.cosmetic.scm.common.PlmPolicies policies;
    private final com.cosmetic.scm.common.QmsPolicies qmsPolicies;

    private static final List<MoStatus> OPEN = List.of(MoStatus.PLANNED, MoStatus.ISSUED);

    private final MfgOrderRepository orders;
    private final MasterLookup lookup;
    private final com.cosmetic.scm.master.ItemRepository itemRepo;
    private final ProductFilingRepository filings;
    private final FilingFactoryRepository filingFactories;
    private final RecallRepository recalls;
    private final OemChangeRepository oemChanges;
    private final OemContractRepository contracts;
    private final OemContractProductRepository contractProducts;
    private final OemQsoRepository oemQsos;
    private final com.cosmetic.scm.oemportal.OemReportRepository oemReports;
    private final com.cosmetic.scm.attachment.AttachmentRepository attachments;
    private final OemSupervisionRepository supervisions;
    private final OemSpecAckRepository specAcks;
    private final QualitySpecRepository specs;
    private final FormulaVersionRepository versions;
    private final FormulaLineRepository formulaLines;
    private final BomRepository boms;
    private final BomLineRepository bomLines;
    private final ComplianceDocRepository complianceDocs;
    private final ConsistencyChecks consistency;
    private final FactoryTests factoryTests;
    private final LabelChecks labels;
    private final MoFactoryReplyRepository factoryReplies;
    private final OwnProductionRepository ownProduction;
    private final com.cosmetic.scm.mes.RoutingStepRepository routing;
    private final TimeProvider time;

    @Value("${scm.oem.require-contract-for-order:false}")
    private boolean requireContract;
    @Value("${scm.oem.require-spec-ack-for-issue:false}")
    private boolean requireSpecAck;
    @Value("${scm.oem.require-qso-review-for-release:false}")
    private boolean requireQsoReview;
    @Value("${scm.oem.require-report-file-for-release:true}")
    private boolean requireReportFile;
    @Value("${scm.oem.supervision-interval-days:90}")
    private int supervisionDays;
    @Value("${scm.compliance.require-consistency-review-for-issue:false}")
    private boolean requireConsistency;
    @Value("${scm.compliance.require-docs-for-release:false}")
    private boolean requireDocs;

    /** 不处理的话会在哪一步被拦住。 */
    public enum Gate {
        ORDER("不能下单"),
        ISSUE("不能发料"),
        RELEASE("不能上市放行");

        private final String label;

        Gate(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    /** gate 为空表示只提醒；ok 时没有 gate。owner：由哪些岗位处理。 */
    public record Check(String key, String title, boolean ok, Gate gate, String gateLabel, String detail, String owner, String route) {
    }

    /** moId 为空是还没下的单。gate：最先会被拦住的一步。 */
    public record View(Long moId, String moNo, MoStatus status, String statusLabel, MoType moType, LocalDate plannedDate, Long fgItemId, String fgCode, String fgName,
                       Long factoryId, String factoryName, String stageLabel, List<Check> checks, long openCount, Gate gate, String gateLabel) {
    }

    /** 下单之前看：选了生产方和成品就能查。 */
    @Transactional(readOnly = true)
    public View preview(Long factoryId, Long fgItemId, com.cosmetic.scm.domain.MoStage stage) {
        Partner f = lookup.partner(factoryId);
        if (f.getKind() != PartnerKind.OEM && f.getKind() != PartnerKind.OWN_FACTORY) {
            throw new BizException(f.getName() + " 不是生产方，请选择受托生产企业或自有工厂");
        }
        Item fg = lookup.item(fgItemId);
        if (fg.getItemType() != ItemType.FG && fg.getItemType() != ItemType.SF) {
            throw new BizException(fg.getName() + " 不是成品");
        }
        // 半成品看它所属的成品；没登记料体的先按成品列出来，提示补登记
        boolean bulkOrder = fg.getItemType() == ItemType.SF || stage == com.cosmetic.scm.domain.MoStage.BULK;
        Long productId = bulkOrder ? fg.productItemId() : fgItemId;
        Item bulk = !bulkOrder && stage == com.cosmetic.scm.domain.MoStage.WHOLE ? null : fg.getItemType() == ItemType.SF ? fg
                : itemRepo.findByBulkOfItemIdOrderById(fg.productItemId()).stream().filter(Item::isActive).findFirst().orElse(null);
        MfgOrder draft = new MfgOrder();
        draft.setMoType(f.getKind() == PartnerKind.OEM ? MoType.OEM : MoType.OWN);
        draft.setFactoryId(factoryId);
        draft.setProductId(productId);
        draft.setFgItemId(bulkOrder && bulk != null ? bulk.getId() : productId);
        draft.setStage(bulkOrder ? com.cosmetic.scm.domain.MoStage.BULK : stage);
        draft.setBulkItemId(bulk == null ? null : bulk.getId());
        draft.setFormulaVersionId(versions.findFirstByFgItemIdAndStatus(productId, FormulaStatus.EFFECTIVE).map(FormulaVersion::getId).orElse(null));
        return views(List.of(draft)).get(0);
    }

    @Transactional(readOnly = true)
    public View forOrder(Long moId) {
        return views(List.of(orders.findById(moId).orElseThrow(() -> BizException.notFound("生产单")))).get(0);
    }

    /** 全部没完工的生产单：最先被拦的在前，同一步的按计划日期。 */
    @Transactional(readOnly = true)
    public List<View> open() {
        return views(orders.findByStatusIn(OPEN)).stream()
                .sorted(Comparator.comparing((View v) -> v.gate() == null ? Gate.values().length : v.gate().ordinal())
                        .thenComparing(v -> v.openCount() == 0).thenComparing(View::plannedDate).thenComparing(View::moId)).toList();
    }

    private List<View> views(List<MfgOrder> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Facts x = load(list);
        return list.stream().map(m -> view(m, x)).toList();
    }

    /** 一次查好的数据，逐单判断时不再查库。 */
    private record Facts(LocalDate today, LocalDateTime now, Map<Long, Item> items, Map<Long, Partner> partners,
                         Map<Long, ProductRegistrations.Status> registrations, Map<Long, Set<Long>> filingFactories, Map<Long, String> recallStops, Map<Long, String> oemStops,
                         List<ContractCoverage.Term> terms, Map<Long, OemContract> contracts, Map<Long, List<ContractCoverage.Line>> bom,
                         Map<ConsistencyChecks.Pair, ConsistencyChecks.Status> consistency, Map<Long, Map<Long, SupplySpecRule.State>> unconfirmed,
                         Map<MfgOrder, List<Long>> materials, LabelChecks.CurrentArtworks artworks, Map<Long, FactoryTests.ProductRow> factoryTests, Map<Long, List<ComplianceDoc>> docs, Map<Long, Long> productVersions,
                         Map<Long, List<OemQsoRule.Term>> qsos, Map<Long, LocalDate> supervised, Set<Long> reported, Set<Long> withFiles,
                         Map<Long, MoFactoryReply> replies) {
    }

    private Facts load(List<MfgOrder> list) {
        LocalDate today = time.today();
        Map<Long, Item> items = lookup.itemMap();
        Set<Long> fgIds = list.stream().map(MfgOrder::getProductId).collect(Collectors.toSet());
        Set<Long> oemIds = list.stream().filter(m -> m.getMoType() == MoType.OEM).map(MfgOrder::getFactoryId).collect(Collectors.toSet());

        Map<Long, String> recallStops = new HashMap<>();
        Set<Long> watched = new java.util.HashSet<>(fgIds);
        Set<Long> bulkOf = list.stream().filter(MfgOrder::bulk).map(MfgOrder::getProductId).collect(Collectors.toSet());
        items.values().stream().filter(i -> i.getMainItemId() != null && bulkOf.contains(i.getMainItemId())).forEach(i -> watched.add(i.getId()));
        recalls.findActiveStops(watched).forEach(r -> recallStops.putIfAbsent(r.getItemId(), r.getRecallNo()));
        Map<Long, String> oemStops = new HashMap<>();
        oemChanges.findByStatusOrderById(OemChangeStatus.STOPPED).forEach(c -> oemStops.putIfAbsent(c.getFactoryId(), c.getChangeNo()));
        List<OemContract> signed = oemIds.isEmpty() ? List.of() : contracts.findByFactoryIdInAndStatusIn(oemIds, OemContractTerms.APPROVED);
        // 品牌供料的物料按受托厂合在一起查确认情况，再逐单取自己用到的
        Map<Long, Map<Long, SupplySpecRule.State>> unconfirmed = new HashMap<>();
        Map<MfgOrder, List<Long>> materials = new IdentityHashMap<>();
        Map<Long, Set<Long>> byFactory = new HashMap<>();
        for (SuppliedMaterials.Need n : SuppliedMaterials.of(list, formulaLines, boms, bomLines)) {
            byFactory.computeIfAbsent(n.factoryId(), k -> new LinkedHashSet<>()).add(n.itemId());
            n.orders().forEach(m -> materials.computeIfAbsent(m, k -> new ArrayList<>()).add(n.itemId()));
        }
        byFactory.forEach((factoryId, ids) -> unconfirmed.put(factoryId, SuppliedMaterials.unconfirmed(factoryId, ids, specs, specAcks)));
        Map<Long, LocalDate> supervised = new HashMap<>();
        if (!oemIds.isEmpty()) {
            supervisions.lastDateByFactory(OemSupervisionService.EFFECTIVE).forEach(r -> supervised.put((Long) r[0], (LocalDate) r[1]));
        }
        // 受托厂申报完工以后才有出厂检验报告，之前不提醒
        Set<Long> moIds = list.stream().filter(m -> m.getMoType() == MoType.OEM).map(MfgOrder::getId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> reported = moIds.isEmpty() ? Set.of() : oemReports.findByMoIdInAndStatus(moIds, com.cosmetic.scm.domain.OemReportStatus.SUBMITTED).stream()
                .map(com.cosmetic.scm.oemportal.OemReport::getMoId).collect(Collectors.toSet());
        Map<Long, ProductRegistrations.Status> registrations = ProductRegistrations.of(filings, fgIds, today);
        return new Facts(today, OemContractTerms.stamp(time.now()), items, lookup.partnerMap(), registrations,
                FilingFactories.load(filingFactories, registrations.values().stream().map(ProductRegistrations.Status::filingId).toList()), recallStops, oemStops,
                OemContractTerms.terms(signed, contractProducts), signed.stream().collect(Collectors.toMap(OemContract::getId, Function.identity())),
                OemContractTerms.bomLines(boms, bomLines, fgIds, items),
                consistency.statuses(list.stream().map(m -> new ConsistencyChecks.Pair(m.getProductId(), m.getFactoryId())).collect(Collectors.toSet())),
                unconfirmed, materials, labels.current(fgIds),
                factoryTests.products().stream().collect(Collectors.toMap(FactoryTests.ProductRow::itemId, Function.identity())),
                complianceDocs.findByFgItemIdInAndStatusIn(fgIds.stream().flatMap(id -> Stream.of(id, items.get(id).productItemId())).collect(Collectors.toSet()), List.of(ComplianceDocStatus.APPROVED, ComplianceDocStatus.PENDING)).stream()
                        .collect(Collectors.groupingBy(ComplianceDoc::getFgItemId)),
                versions.findAllById(list.stream().map(MfgOrder::getFormulaVersionId).filter(Objects::nonNull).distinct().toList()).stream()
                        .collect(Collectors.toMap(FormulaVersion::getId, FormulaVersion::productVersionId)),
                OemQsoTerms.load(oemQsos, oemIds), supervised, reported, reported.isEmpty() ? Set.of()
                        : Set.copyOf(attachments.findOwnerIdsWithFiles(com.cosmetic.scm.domain.OwnerType.MFG_ORDER, reported)),
                factoryReplies.latest(moIds));
    }

    private View view(MfgOrder m, Facts x) {
        // 备案、合同、一致性审核都看成品；只配制料体的单子做的是半成品
        Item fg = x.items().get(m.getProductId());
        Item made = x.items().get(m.getFgItemId());
        Partner f = x.partners().get(m.getFactoryId());
        Collector c = new Collector(m.getStatus());
        if ((m.bulk() || m.filling()) && m.getBulkItemId() == null) {
            c.bad("BULK_ITEM", "半成品（料体）", "这个产品还没有登记半成品，不能分段委托。请在物料里新增，写明所属成品、使用期限和依据", "主数据、质量", "/master?tab=items", Gate.ORDER);
        }
        if (m.getMoType() == MoType.OEM && m.getId() != null) {
            order(c, m, x);
        }
        if (m.getMoType() == MoType.OWN) {
            own(c, m, fg);
        }
        factory(c, m, fg, f, x);
        product(c, fg, x);
        filingFactory(c, fg, f, x);
        if (m.getMoType() == MoType.OEM) {
            contract(c, m, fg, f, x);
        }
        consistency(c, m, x);
        if (m.getMoType() == MoType.OEM) {
            specAcks(c, m, x);
        }
        // 标签上标的是灌装和包装的那家，放行、出厂检验也只针对成品
        if (!m.bulk()) {
            label(c, fg, f, x);
            release(c, m, fg, x);
        }
        if (m.getMoType() == MoType.OEM) {
            oversight(c, f, x);
            if (m.getId() != null && !m.bulk() && x.reported().contains(m.getId())) {
                reportFile(c, m, x);
            }
        }
        Gate first = c.out.stream().map(Check::gate).filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
        return new View(m.getId(), m.getMoNo(), m.getStatus(), m.getStatus() == null ? null : m.getStatus().getLabel(), m.getMoType(), m.getPlannedDate(), made.getId(), made.getCode(),
                made.getName(), f.getId(), f.getName(), m.getStage().getLabel(), c.out, c.out.stream().filter(k -> !k.ok()).count(), first, first == null ? null : first.getLabel());
    }

    /** 自产：开关打开着，有能用的工艺路线。发料以后批记录已经固化，不再提醒。 */
    private void own(Collector c, MfgOrder m, Item fg) {
        if (!ownProduction.current().isEnabled()) {
            c.bad("OWN_PRODUCTION", "自有生产", "没有打开，不能下自产工单", "管理员", "/production?tab=orders", Gate.ORDER);
        }
        if (m.getStatus() == MoStatus.ISSUED) {
            return;
        }
        com.cosmetic.scm.domain.rules.BatchRecordRule.routingProblem(fg.getName(), routing.findEffective(fg.getId()).stream()
                .map(com.cosmetic.scm.mes.RoutingStep::isBulkStep).toList(), m.getStage()).ifPresentOrElse(
                        p -> c.bad("ROUTING", "工艺路线", p, "生产计划维护，质量安全负责人签批", "/formulas?tab=routing", Gate.ISSUE),
                        () -> c.ok("ROUTING", "工艺路线", "已签批，发料时生成批生产记录"));
    }

    /** 委托单自己的审批和受托厂接单。 */
    private void order(Collector c, MfgOrder m, Facts x) {
        String route = "/production?tab=orders";
        if (m.getApprovalStatus() == com.cosmetic.scm.domain.PoApproval.PENDING) {
            c.bad("APPROVAL", m.rework() ? "返工单批准" : "委托单审批", m.getApprovalReason() + "，还没有审批，受托厂也看不到", m.rework() ? "质量部门" : "另一位生产或管理员", route, Gate.ISSUE);
            return;
        }
        var state = MoFactoryReply.state(m, x.replies().get(m.getId()));
        switch (state) {
            case CONFIRMED -> c.ok("FACTORY_REPLY", "受托厂接单", "已确认第 " + m.getRevisionNo() + " 版");
            case DISPUTED -> c.bad("FACTORY_REPLY", "受托厂接单", "受托厂有异议：" + x.replies().get(m.getId()).getNote(), "生产计划", route, Gate.ISSUE);
            default -> c.bad("FACTORY_REPLY", "受托厂接单", "第 " + m.getRevisionNo() + " 版" + state.getLabel(), "受托厂在门户确认，不用门户的由生产登记", route);
        }
    }

    private void factory(Collector c, MfgOrder m, Item fg, Partner f, Facts x) {
        String action = m.getMoType() == MoType.OEM ? "受托厂" : "工厂";
        String oemStop = x.oemStops().get(f.getId());
        List<String> scope = f.missingConditionsFor(fg);
        if (!f.isQualified()) {
            c.bad("FACTORY", action + "资质", "不在合格名录内", "采购、质量", "/master?tab=partners", Gate.ORDER, Gate.ISSUE);
        } else if (f.licenseExpired(x.today())) {
            c.bad("FACTORY", action + "资质", "生产许可证已于 " + f.getLicenseExpiry() + " 过期", "采购、质量", "/master?tab=partners", Gate.ORDER, Gate.ISSUE);
        } else if (!scope.isEmpty()) {
            c.bad("FACTORY", action + "资质", "许可项目没有标注具备" + String.join("、", scope) + "化妆品生产条件", "采购、质量", "/master?tab=partners", Gate.ORDER);
        } else {
            c.ok("FACTORY", action + "资质", "在合格名录内" + (f.getLicenseExpiry() == null ? "" : "，许可证 " + f.getLicenseExpiry() + " 到期"));
        }
        if (oemStop != null) {
            c.bad("OEM_STOP", "停止委托", "经评估不再满足委托生产需要（" + oemStop + "），还没有恢复委托", "质量安全负责人", "/oem-supervision?tab=changes", Gate.ORDER, Gate.ISSUE);
        }
        String recall = !m.bulk() ? x.recallStops().get(fg.getId()) : x.recallStops().entrySet().stream()
                .filter(e -> x.items().get(e.getKey()).productItemId().equals(m.getProductId())).map(Map.Entry::getValue).findFirst().orElse(null);
        if (recall != null) {
            c.bad("RECALL_STOP", "召回停产", "正在召回（" + recall + "），还没有解除停产", "质量安全负责人", "/quality-events?tab=recalls", Gate.ORDER, Gate.ISSUE);
        }
    }

    private void product(Collector c, Item fg, Facts x) {
        var s = x.registrations().get(fg.getId());
        String title = "注册备案";
        String route = "/formulas?tab=filings";
        String owner = "主数据、质量";
        switch (s.state()) {
            case OK -> {
                if (fg.getFilingNo() == null || fg.getFilingNo().isBlank()) {
                    c.bad("FILING", title, "物料上没有备案或注册编号", owner, route, Gate.RELEASE);
                } else {
                    c.ok("FILING", title, fg.getFilingNo());
                }
            }
            case NOT_FILED -> c.bad("FILING", title, "还没有完成备案，做出来也不能上市；属于特殊化妆品的，注册后才能生产", owner, route, Gate.RELEASE);
            case CANCELLED -> c.bad("FILING", title, "注册备案已经注销，要重新办理", owner, route, Gate.ORDER, Gate.ISSUE, Gate.RELEASE);
            default -> c.bad("FILING", title, ProductRegistrations.problem(fg, s) + "，特殊化妆品注册后才能生产", owner, route, Gate.ORDER, Gate.ISSUE, Gate.RELEASE);
        }
    }

    /** 没有现行注册备案的已经在上一项说明，这里不再列。 */
    private void filingFactory(Collector c, Item fg, Partner f, Facts x) {
        var s = x.registrations().get(fg.getId());
        var coverage = FilingFactories.coverage(s, x.filingFactories(), f.getId());
        if (coverage == null) {
            return;
        }
        String title = "备案的生产企业";
        String route = "/formulas?tab=filings";
        switch (coverage) {
            case COVERED -> c.ok("FILING_FACTORY", title, f.getName() + " 在 " + s.filed().filingNo() + " 填报的生产企业里");
            case UNKNOWN -> c.bad("FILING_FACTORY", title, "现行的注册备案还没有登记生产企业，请照备案凭证补登", "质量安全负责人", route);
            case NOT_COVERED -> c.bad("FILING_FACTORY", title, f.getName() + " 不在 " + s.filed().filingNo() + " 填报的生产企业里，要先办理生产企业变更"
                    + (s.filed().special() ? "，完成后才能生产" : "，完成后才能上市"), "主数据、质量", route,
                    s.filed().special() ? new Gate[] {Gate.ORDER, Gate.ISSUE, Gate.RELEASE} : new Gate[] {Gate.RELEASE});
        }
    }

    private void contract(Collector c, MfgOrder m, Item fg, Partner f, Facts x) {
        // 已经下的单按下单那一刻核对，和总览、自查一致
        var cover = ContractCoverage.covering(x.terms(), f.getId(), fg.getId(), m.getStage(), m.getCreatedAt() == null ? x.now() : m.getCreatedAt());
        String route = m.getId() == null ? "/oem-contracts" : "/oem-contracts?tab=orders";
        if (cover.isEmpty()) {
            c.bad("CONTRACT", "委托生产合同", "没有覆盖这个成品" + (m.getStage() == com.cosmetic.scm.domain.MoStage.WHOLE ? "" : "（" + m.getStage().getLabel() + "）") + "的有效委托生产合同", "采购、质量安全负责人", route, (requireContract || qmsPolicies.enabled("OEM_REQUIRE_CONTRACT")) ? new Gate[] {Gate.ORDER} : new Gate[0]);
            return;
        }
        OemContract k = x.contracts().get(cover.get().id());
        List<String> mismatches = ContractCoverage.supplyMismatches(fg.getName(), k.getRmSupply(), k.getPkSupply(), m.getStage(), x.bom().getOrDefault(fg.getId(), List.of()));
        String basis = "依据委托生产合同 " + k.getContractNo() + "（" + k.getValidTo() + " 到期）";
        if (mismatches.isEmpty()) {
            c.ok("CONTRACT", "委托生产合同", basis);
        } else {
            c.bad("CONTRACT", "委托生产合同", basis + "，合同约定的物料采购分工和 BOM 不一致：" + String.join("；", mismatches), "采购、主数据", "/oem-contracts");
        }
    }

    private void consistency(Collector c, MfgOrder m, Facts x) {
        var s = x.consistency().get(new ConsistencyChecks.Pair(m.getProductId(), m.getFactoryId()));
        String title = "生产一致性审核";
        String route = "/formulas?tab=consistency";
        String owner = "质量、主数据送审，质量安全负责人审核";
        ConsistencyRule.State st = s.state();
        String detail = switch (st) {
            case OK -> s.last().getReviewNo() + " 一致，" + s.dueOn() + " 前回顾";
            case DUE -> s.last().getReviewNo() + " 已到回顾日期（" + s.dueOn() + "）";
            case NONE -> "这个成品在这家生产方还没有审核过，首次生产前要审核";
            case CHANGED -> "上次审核后" + String.join("、", s.changes()) + "变了，要重新审核";
            case FAILED -> s.last().getReviewNo() + " 结论是不一致，纠正后要重新审核";
        };
        if (st == ConsistencyRule.State.OK) {
            c.ok("CONSISTENCY", title, detail);
        } else {
            boolean blocks = st == ConsistencyRule.State.FAILED || ((requireConsistency || policies.enabled("CONSISTENCY_REQUIRE_REVIEW")) && st.isUncovered());
            c.bad("CONSISTENCY", title, detail, owner, route, blocks ? new Gate[] {Gate.ISSUE} : new Gate[0]);
        }
    }

    private void specAcks(Collector c, MfgOrder m, Facts x) {
        Map<Long, SupplySpecRule.State> all = x.unconfirmed().getOrDefault(m.getFactoryId(), Map.of());
        List<Long> mine = x.materials().getOrDefault(m, List.of());
        if (mine.isEmpty()) {
            c.ok("SPEC_ACK", "品牌供料验收标准", "这张单没有品牌供料的物料");
            return;
        }
        List<String> gaps = mine.stream().filter(all::containsKey).map(id -> x.items().get(id).getName() + "（" + all.get(id).getLabel() + "）").toList();
        if (gaps.isEmpty()) {
            c.ok("SPEC_ACK", "品牌供料验收标准", mine.size() + " 个物料都已提供，受托厂已确认现行版本");
        } else {
            c.bad("SPEC_ACK", "品牌供料验收标准", String.join("、", gaps), "质量建标准，受托厂在门户确认", "/specs?tab=oem", (requireSpecAck || qmsPolicies.enabled("OEM_REQUIRE_SPEC_ACK")) ? new Gate[] {Gate.ISSUE} : new Gate[0]);
        }
    }

    private void label(Collector c, Item fg, Partner f, Facts x) {
        String title = "标签设计稿";
        List<String> stale = x.artworks().stale(fg.getId());
        if (!stale.isEmpty()) {
            c.bad("LABEL", title, String.join("、", stale) + " 批准后配方变了，要重新评审", "主数据、质量安全负责人", "/artworks");
            return;
        }
        var r = x.artworks().check(fg.getId(), f);
        if (r.status() == LabelMakerRule.Status.OK) {
            c.ok("LABEL", title, "标注的生产企业和这家一致");
            return;
        }
        String detail = switch (r.status()) {
            case NO_ARTWORK -> "没有已批准的标签设计稿，放行时只能人工核对标签";
            case MISMATCH -> "标注的生产企业里没有这家：" + String.join("；", r.details());
            default -> r.status().getLabel() + (r.details().isEmpty() ? "" : "（" + String.join("；", r.details()) + "）");
        };
        c.bad("LABEL", title, detail, "主数据、质量安全负责人", "/artworks", r.status() == LabelMakerRule.Status.MISMATCH ? new Gate[] {Gate.RELEASE} : new Gate[0]);
    }

    private void release(Collector c, MfgOrder m, Item fg, Facts x) {
        var t = x.factoryTests().get(fg.getId());
        if (t != null && t.factoryTests().isEmpty()) {
            c.bad("FACTORY_TEST", "成品质量标准", t.statusLabel() + (t.pendingMarked() ? "，" + t.pendingSpecNo() + " 待签批" : ""), "质量", "/specs?tab=factory");
        } else if (t != null) {
            c.ok("FACTORY_TEST", "成品质量标准", t.specNo() + "，出厂检验项目 " + t.factoryTests().size() + " 项");
        }
        // 其他规格的资料登记在主规格上
        List<ComplianceDoc> docs = Stream.of(fg.getId(), fg.productItemId()).distinct().flatMap(id -> x.docs().getOrDefault(id, List.of()).stream()).toList();
        Long version = m.getFormulaVersionId();
        List<String> missing = ComplianceService.missingIn(docs, version == null ? List.of() : List.of(version, x.productVersions().getOrDefault(version, version)));
        if (missing.isEmpty()) {
            c.ok("DOCS", "安全评估和标签资料", "都已签批");
        } else {
            c.bad("DOCS", "安全评估和标签资料", "这个配方版本还缺已签批的" + String.join("、", missing), "质量", "/compliance", (requireDocs || policies.enabled("COMPLIANCE_REQUIRE_DOCS")) ? new Gate[] {Gate.RELEASE} : new Gate[0]);
        }
    }

    private void reportFile(Collector c, MfgOrder m, Facts x) {
        String title = "出厂检验报告文件";
        if (x.withFiles().contains(m.getId())) {
            c.ok("REPORT_FILE", title, "委托单上有附件，放行时由质量安全负责人选看过的报告");
        } else {
            c.bad("REPORT_FILE", title, "受托厂已申报完工，还没有上传报告；完工入库后受托厂不能再上传，请先让它补传", "生产计划、质量", "/production",
                    (requireReportFile && qmsPolicies.enabled("OEM_REQUIRE_REPORT_FILE")) ? new Gate[] {Gate.RELEASE} : new Gate[0]);
        }
    }

    private void oversight(Collector c, Partner f, Facts x) {
        var name = OemQsoRule.on(x.qsos().getOrDefault(f.getId(), List.of()), x.today());
        if (name.isPresent()) {
            c.ok("OEM_QSO", "受托厂质量安全负责人", name.get() + " 在任");
        } else {
            c.bad("OEM_QSO", "受托厂质量安全负责人", "没有登记在任的负责人，放行时核对不了生产和质量记录是谁审核的", "质量", "/master?tab=partners",
                    (requireQsoReview || qmsPolicies.enabled("OEM_REQUIRE_QSO_REVIEW")) ? new Gate[] {Gate.RELEASE} : new Gate[0]);
        }
        LocalDate last = x.supervised().get(f.getId());
        if (SupervisionRule.due(1, last, x.today(), supervisionDays)) {
            c.bad("SUPERVISION", "受托生产监督", last == null ? "还没有监督记录" : "最近一次是 " + last + "，超过 " + supervisionDays + " 天", "质量、生产计划", "/oem-supervision?tab=factories");
        } else {
            c.ok("SUPERVISION", "受托生产监督", "最近一次 " + last);
        }
    }

    /** 收集各项；一项会在几步拦住时，取这张单还没走到的第一步。已经过去的步骤不再提示会拦。 */
    private static final class Collector {

        private final List<Check> out = new ArrayList<>();
        private final Gate next;

        private Collector(MoStatus status) {
            this.next = status == null ? Gate.ORDER : status == MoStatus.PLANNED ? Gate.ISSUE : Gate.RELEASE;
        }

        private void ok(String key, String title, String detail) {
            out.add(new Check(key, title, true, null, null, detail, null, null));
        }

        private void bad(String key, String title, String detail, String owner, String route, Gate... gates) {
            Gate g = Arrays.stream(gates).filter(k -> k.compareTo(next) >= 0).min(Comparator.naturalOrder()).orElse(null);
            out.add(new Check(key, title, false, g, g == null ? "提醒" : g.getLabel(), detail, owner, route));
        }
    }
}
