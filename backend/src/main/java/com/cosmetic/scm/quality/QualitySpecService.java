package com.cosmetic.scm.quality;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.attachment.AttachmentRepository;
import com.cosmetic.scm.domain.InspectionStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.ResultSource;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.domain.SpecStatus;
import com.cosmetic.scm.domain.rules.SpecLimit;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.purchase.PurchaseOrderRepository;
import com.cosmetic.scm.qms.Deviation;
import com.cosmetic.scm.qms.DeviationRepository;
import com.cosmetic.scm.qms.DeviationService;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 质量标准和批次检验。标准按物料建立，每次修改是一个新版本，QSO 签批后生效，旧版本自动替代。
 * 有生效标准的物料，放行前最近一次有效检验必须合格；没有标准的照旧按检验报告编号放行。
 * 标准里标了“可采用供方报告”的项目可以不自检，照供应商或受托厂的检验报告录入，仍按限度判定。
 * 成品的标准要标出出厂检验项目（检查要点附 2 第 13 项），上市放行时按它核对检验记录，见 FactoryTests。
 * 规则都是默认值，见 docs/PLM-默认规则.md。
 */
@Service
@RequiredArgsConstructor
public class QualitySpecService {

    private final QualitySpecRepository specs;
    private final QualitySpecLineRepository lines;
    private final BatchInspectionRepository inspections;
    private final BatchInspectionResultRepository results;
    private final BatchRepository batches;
    private final ItemRepository items;
    private final PartnerRepository partners;
    private final DeviationRepository deviations;
    private final DeviationService deviationService;
    private final FactoryTests factoryTests;
    private final AttachmentRepository attachments;
    private final PurchaseOrderRepository purchaseOrders;
    private final MfgOrderRepository mfgOrders;
    private final MasterLookup lookup;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record LineReq(@NotBlank(message = "请填写检测项目") @Size(max = 60) String name, @Size(max = 100) String method, @Size(max = 20) String unit,
                          @Digits(integer = 14, fraction = 4, message = "下限最多 4 位小数") BigDecimal minValue,
                          @Digits(integer = 14, fraction = 4, message = "上限最多 4 位小数") BigDecimal maxValue, @Size(max = 200) String criteria, Boolean coaAllowed,
                          Boolean factoryTest) {

        /** 不标出厂检验项目：原料、包材的标准用。 */
        public LineReq(String name, String method, String unit, BigDecimal minValue, BigDecimal maxValue, String criteria, Boolean coaAllowed) {
            this(name, method, unit, minValue, maxValue, criteria, coaAllowed, null);
        }
    }

    public record CreateReq(@NotNull(message = "请选择物料") Long itemId, @NotBlank(message = "请写明制定或修改的原因") @Size(max = 300) String changeNote,
                            @NotEmpty(message = "请至少设一个检测项目") @Size(max = 50, message = "检测项目最多 50 个") List<@Valid LineReq> lines,
                            @Size(max = 300, message = "取样要求最多 300 字") String samplingPlan,
                            @Min(value = 1, message = "连续采用供方报告的批数至少是 1") @Max(value = 50, message = "连续采用供方报告的批数最多 50") Integer coaMaxStreak) {
    }

    public record ApproveReq(@NotBlank(message = "请输入签批密码") String password) {
    }

    public record NoteReq(@NotBlank(message = "请写明原因") @Size(max = 300) String note) {
    }

    public record ResultReq(@NotNull(message = "请选择检测项目") Long lineId, @Digits(integer = 14, fraction = 4, message = "实测值最多 4 位小数") BigDecimal value,
                            @Size(max = 200) String text, Boolean passed, ResultSource source) {
    }

    public record InspectReq(@NotNull(message = "请选择检验日期") LocalDate inspectedDate, @NotEmpty(message = "请填写检验结果") List<@Valid ResultReq> results, @Size(max = 500) String note,
                             @Size(max = 200, message = "取样情况最多 200 字") String sampleNote, @Size(max = 60, message = "供方报告编号最多 60 字") String coaNo,
                             @Size(max = 20) String inspectKind) {
        public InspectReq(LocalDate inspectedDate, List<ResultReq> results, String note, String sampleNote, String coaNo) {
            this(inspectedDate, results, note, sampleNote, coaNo, null);
        }
    }

    public record LineView(Long id, int lineNo, String name, String method, String unit, BigDecimal minValue, BigDecimal maxValue, String criteria, String limitText, boolean judgedBySystem,
                           boolean coaAllowed, boolean factoryTest) {
    }

    public record SpecView(Long id, String specNo, Long itemId, String itemCode, String itemName, String itemTypeLabel, int versionNo, SpecStatus status, String statusLabel,
                           String changeNote, String rejectNote, String createdBy, LocalDateTime createdAt, String approvedBy, LocalDateTime approvedAt, List<LineView> lines,
                           String samplingPlan, Integer coaMaxStreak) {
    }

    public record ResultView(Long lineId, BigDecimal value, String text, boolean passed, ResultSource source) {
    }

    public record InspectionView(Long id, String inspectionNo, Long specId, String specNo, int specVersion, LocalDate inspectedDate, String inspector, String note, boolean passed,
                                 InspectionStatus status, String statusLabel, String voidReason, String voidedBy, Long deviationId, String deviationNo, LocalDateTime createdAt, List<ResultView> results,
                                 String sampleNote, String coaNo, String inspectKind) {
    }

    /**
     * 放行弹窗用：生效标准、这个批次的检验记录，以及现在放不了行的原因（能放行时为空）。
     * coaBlocker：标准里有可采用供方报告的项目、但这批不能采用时的原因；能采用或标准里没有这类项目时为空。
     * factoryTests：成品批次的出厂检验项目核对结果，只提醒；原料、包材为空。
     */
    public record Panel(SpecView spec, List<InspectionView> inspections, String blocker, String supplierName, String coaBlocker, String defaultCoaNo,
                        FactoryTests.Check factoryTests) {
    }

    /** 检验结果导出：每次检验的每个项目一行。 */
    public record ExportRow(String inspectionNo, String batchNo, String itemCode, String itemName, String itemType, String supplierName, String extBatchNo, String spec,
                            LocalDate inspectedDate, String inspector, String sampleNote, String coaNo, String testName, boolean factoryTest, String method, String limits, String result, String source,
                            String judgement, String conclusion, String status, String voidReason, String deviationNo, String note) {
    }

    public record SpecSummary(long activeItemsTotal, long coveredItems, Double coverageRatePct,
                              long rmTotal, long rmCovered, long pkTotal, long pkCovered, long fgTotal, long fgCovered,
                              long pendingSpecs, long inspections30dTotal, long inspections30dPassed,
                              Double firstPassRate30dPct) {
    }

    @Transactional(readOnly = true)
    public List<SpecView> list() {
        return listAll();
    }

    @Transactional(readOnly = true)
    public List<SpecView> listAll() {
        return views(specs.findAll().stream()
                .sorted(java.util.Comparator.comparing(QualitySpec::getId).reversed()).toList());
    }

    @Transactional(readOnly = true)
    public SpecSummary summary() {
        List<Item> activeItems = items.findAll().stream().filter(Item::isActive).toList();
        Set<Long> coveredIds = itemsWithSpec();
        long rmTotal = activeItems.stream().filter(i -> i.getItemType() == ItemType.RM).count();
        long rmCov = activeItems.stream().filter(i -> i.getItemType() == ItemType.RM && coveredIds.contains(i.getId())).count();
        long pkTotal = activeItems.stream().filter(i -> i.getItemType() == ItemType.PK).count();
        long pkCov = activeItems.stream().filter(i -> i.getItemType() == ItemType.PK && coveredIds.contains(i.getId())).count();
        long fgTotal = activeItems.stream().filter(i -> i.getItemType() == ItemType.FG).count();
        long fgCov = activeItems.stream().filter(i -> i.getItemType() == ItemType.FG && coveredIds.contains(i.getId())).count();
        long total = activeItems.size();
        long covered = activeItems.stream().filter(i -> coveredIds.contains(i.getId())).count();
        Double covRate = total == 0 ? null : Math.round(covered * 1000.0 / total) / 10.0;
        long pending = specs.findByStatusOrderById(SpecStatus.PENDING).size();
        LocalDate since = time.today().minusDays(30);
        List<BatchInspection> recent30 = inspections.findAllByOrderByIdAsc().stream()
                .filter(i -> i.getStatus() == InspectionStatus.VALID && i.getInspectedDate() != null && !i.getInspectedDate().isBefore(since))
                .toList();
        long passed30 = recent30.stream().filter(BatchInspection::isPassed).count();
        Double passRate = recent30.isEmpty() ? null : Math.round(passed30 * 1000.0 / recent30.size()) / 10.0;
        return new SpecSummary(total, covered, covRate, rmTotal, rmCov, pkTotal, pkCov, fgTotal, fgCov,
                pending, recent30.size(), passed30, passRate);
    }

    @Transactional(readOnly = true)
    public Optional<SpecView> effective(Long itemId) {
        return specs.findFirstByItemIdAndStatus(itemId, SpecStatus.EFFECTIVE).map(s -> views(List.of(s)).get(0));
    }

    @Transactional(readOnly = true)
    public List<SpecView> waitingSignature() {
        return views(specs.findByStatusOrderById(SpecStatus.PENDING));
    }

    /** 有生效标准的物料 id，上线检查用。 */
    @Transactional(readOnly = true)
    public Set<Long> itemsWithSpec() {
        return specs.findByStatusIn(List.of(SpecStatus.EFFECTIVE)).stream().map(QualitySpec::getItemId).collect(Collectors.toSet());
    }

    @LocksFirst
    @Transactional
    public SpecView create(CreateReq req) {
        // 同一物料只能有一个待签批的版本：要先锁物料，而且是事务第一句
        Item item = items.lockById(req.itemId()).orElseThrow(() -> BizException.notFound("物料"));
        if (specs.findFirstByItemIdAndStatus(item.getId(), SpecStatus.PENDING).isPresent()) {
            throw new BizException(item.getName() + " 已有一个待签批的标准，签批或退回后再提交新版本");
        }
        Set<String> names = new HashSet<>();
        for (LineReq l : req.lines()) {
            if (!names.add(l.name().trim())) {
                throw new BizException("检测项目“" + l.name().trim() + "”重复了");
            }
            if (l.minValue() != null && l.maxValue() != null && l.minValue().compareTo(l.maxValue()) > 0) {
                throw new BizException("检测项目“" + l.name().trim() + "”的下限大于上限");
            }
        }
        long coaLines = req.lines().stream().filter(l -> Boolean.TRUE.equals(l.coaAllowed())).count();
        if (req.coaMaxStreak() != null && coaLines == 0) {
            throw new BizException("没有可采用供方报告的项目，不用填连续采用的批数");
        }
        List<String> factoryLines = req.lines().stream().filter(l -> Boolean.TRUE.equals(l.factoryTest())).map(l -> l.name().trim()).toList();
        boolean fg = item.getItemType() == ItemType.FG;
        if (fg && factoryLines.isEmpty()) {
            throw new BizException("请标出哪些是出厂检验项目：成品每批上市前至少要检验这些项目");
        }
        if (!fg && !factoryLines.isEmpty()) {
            throw new BizException("只有成品的标准要标出厂检验项目，" + item.getName() + " 是" + item.getItemType().getLabel());
        }
        QualitySpec s = new QualitySpec();
        s.setSpecNo(docNo.next("QS", time.today()));
        s.setItemId(item.getId());
        s.setVersionNo(specs.maxVersion(item.getId()) + 1);
        s.setStatus(SpecStatus.PENDING);
        s.setChangeNote(req.changeNote().trim());
        s.setCreatedBy(currentUser.usernameOrSystem());
        s.setCreatedAt(time.now());
        s.setSamplingPlan(blankToNull(req.samplingPlan()));
        s.setCoaMaxStreak(req.coaMaxStreak());
        specs.save(s);
        int n = 1;
        for (LineReq l : req.lines()) {
            QualitySpecLine x = new QualitySpecLine();
            x.setSpecId(s.getId());
            x.setLineNo(n++);
            x.setName(l.name().trim());
            x.setMethod(blankToNull(l.method()));
            x.setUnit(blankToNull(l.unit()));
            x.setMinValue(l.minValue());
            x.setMaxValue(l.maxValue());
            x.setCriteria(blankToNull(l.criteria()));
            x.setCoaAllowed(Boolean.TRUE.equals(l.coaAllowed()));
            x.setFactoryTest(Boolean.TRUE.equals(l.factoryTest()));
            lines.save(x);
        }
        String coaText = coaLines == 0 ? "" : "，其中 " + coaLines + " 个可采用供方报告" + (s.getCoaMaxStreak() == null ? "" : "（最多连续 " + s.getCoaMaxStreak() + " 批）");
        audit.log("提交质量标准", s.getSpecNo(), item.getName() + " V" + s.getVersionNo() + "，" + req.lines().size() + " 个项目" + coaText
                + (fg ? "，出厂检验项目：" + shorten(String.join("、", factoryLines), 300) : "") + "：" + s.getChangeNote());
        return views(List.of(s)).get(0);
    }

    @Transactional
    public SpecView approve(Long id, ApproveReq req) {
        QualitySpec s = specs.lockById(id).orElseThrow(() -> BizException.notFound("质量标准"));
        requirePending(s, "签批");
        AppUser signer = signature.verifyQso(req.password(), null);
        if (signer.getUsername().equals(s.getCreatedBy())) {
            throw new BizException("签批人不能是提交人");
        }
        specs.findFirstByItemIdAndStatus(s.getItemId(), SpecStatus.EFFECTIVE).ifPresent(old -> {
            old.setStatus(SpecStatus.SUPERSEDED);
            specs.save(old);
        });
        s.setStatus(SpecStatus.EFFECTIVE);
        s.setApprovedBy(signer.getUsername());
        s.setApprovedAt(time.now());
        specs.save(s);
        audit.log("签批质量标准", s.getSpecNo(), lookup.item(s.getItemId()).getName() + " V" + s.getVersionNo() + " 生效");
        return views(List.of(s)).get(0);
    }

    @Transactional
    public SpecView reject(Long id, NoteReq req) {
        QualitySpec s = specs.lockById(id).orElseThrow(() -> BizException.notFound("质量标准"));
        requirePending(s, "退回");
        s.setStatus(SpecStatus.REJECTED);
        s.setRejectNote(req.note().trim());
        specs.save(s);
        audit.log("退回质量标准", s.getSpecNo(), lookup.item(s.getItemId()).getName() + " V" + s.getVersionNo(), req.note().trim());
        return views(List.of(s)).get(0);
    }

    @Transactional(readOnly = true)
    public Panel panel(Long batchId) {
        Batch b = batches.findById(batchId).orElseThrow(() -> BizException.notFound("批次"));
        Optional<QualitySpec> spec = specs.findFirstByItemIdAndStatus(b.getItemId(), SpecStatus.EFFECTIVE);
        SpecView view = spec.map(s -> views(List.of(s)).get(0)).orElse(null);
        // 标准里没有可采用供方报告的项目时不用算，页面上也不显示
        String coaBlocker = view != null && view.lines().stream().anyMatch(LineView::coaAllowed) ? coaBlocker(b, spec.get(), lookup.item(b.getItemId())).orElse(null) : null;
        String supplier = b.getPartnerId() == null ? null : lookup.partner(b.getPartnerId()).getName();
        return new Panel(view, inspectionViews(inspections.findByBatchIdOrderByIdDesc(batchId)), blocker(b).orElse(null), supplier, coaBlocker, b.getCoaNo(),
                lookup.item(b.getItemId()).getItemType() == ItemType.FG ? factoryTests.forBatches(List.of(b)).get(b.getId()) : null);
    }

    /**
     * 这批能不能采用供方报告，不能时返回原因。预览时不加锁；录入时调用方要已经锁了批次和供方。
     * 供方要在合格名录里；标准设了连续批数上限的，这家供方的这个物料要先有一次全项自检合格，之后连续采用的批数不能超过上限。
     */
    private Optional<String> coaBlocker(Batch b, QualitySpec spec, Item item) {
        if (b.getPartnerId() == null || b.getSourceType() == SourceType.OPEN) {
            return Optional.of("这批是期初导入的，没有供方报告可以采用，请自检");
        }
        Partner p = lookup.partner(b.getPartnerId());
        if (p.getKind() != PartnerKind.SUPPLIER && p.getKind() != PartnerKind.OEM) {
            return Optional.of("这批是自产的，没有供方报告可以采用，请自检");
        }
        if (!p.usable(time.today())) {
            return Optional.of(p.getName() + " 不在合格名录或资质已过期，不能采用其检验报告，请自检");
        }
        Integer max = spec.getCoaMaxStreak();
        if (max == null) {
            return Optional.empty();
        }
        List<BatchInspection> full = inspections.fullTests(item.getId(), p.getId(), InspectionStatus.VALID, PageRequest.of(0, 1));
        String who = p.getName() + " 的" + item.getName();
        if (full.isEmpty()) {
            return Optional.of(who + "还没有全项自检的记录，这批要全项自检");
        }
        if (!full.get(0).isPassed()) {
            return Optional.of(who + "最近一次全项自检 " + full.get(0).getInspectionNo() + " 不合格，这批要全项自检");
        }
        long streak = inspections.coaBatchesSince(item.getId(), p.getId(), InspectionStatus.VALID, full.get(0).getId(), b.getId());
        if (streak >= max) {
            return Optional.of(who + "已连续 " + streak + " 批采用供方报告（标准规定最多 " + max + " 批），这批要全项自检");
        }
        return Optional.empty();
    }

    /** 供方报告的扫描件：批次上，或者来源的采购单、委托单上（供应商和受托厂在门户里传到单据上）。系统不判断附件内容。 */
    private boolean hasSupplierReport(Batch b) {
        if (attachments.existsByOwnerTypeAndOwnerId(OwnerType.BATCH, b.getId())) {
            return true;
        }
        if (b.getSourceType() == SourceType.PO) {
            return purchaseOrders.findByPoNo(b.getSourceNo()).map(o -> attachments.existsByOwnerTypeAndOwnerId(OwnerType.PURCHASE_ORDER, o.getId())).orElse(false);
        }
        return b.getSourceType() == SourceType.MO
                && mfgOrders.findByMoNo(b.getSourceNo()).map(m -> attachments.existsByOwnerTypeAndOwnerId(OwnerType.MFG_ORDER, m.getId())).orElse(false);
    }

    /** 放行前检查，调用方要已经锁了批次。没有生效标准的不检查。 */
    @Transactional(readOnly = true)
    public Optional<String> blocker(Batch b) {
        if (specs.findFirstByItemIdAndStatus(b.getItemId(), SpecStatus.EFFECTIVE).isEmpty()) {
            return Optional.empty();
        }
        Optional<BatchInspection> last = inspections.findFirstByBatchIdAndStatusOrderByIdDesc(b.getId(), InspectionStatus.VALID);
        if (last.isEmpty()) {
            return Optional.of(lookup.item(b.getItemId()).getName() + " 有生效的质量标准，请先录入检验结果");
        }
        if (!last.get().isPassed()) {
            return Optional.of("最近一次检验 " + last.get().getInspectionNo() + " 不合格，不能放行；偏差处理完后复检合格才能放行，或判定不合格");
        }
        return Optional.empty();
    }

    @Transactional
    public Panel record(Long batchId, InspectReq req) {
        Batch b = batches.lockById(batchId).orElseThrow(() -> BizException.notFound("批次"));
        String kind = blankToNull(req.inspectKind()) == null ? "ROUTINE" : req.inspectKind().trim().toUpperCase();
        if (!List.of("ROUTINE", "POST_RELEASE", "RETAIN_RETEST").contains(kind)) {
            throw new BizException("不支持的检验类型：" + kind);
        }
        // 状态不对的在锁供方之前就退出：对账会先锁供方、再碰已放行的批次，顺序反过来会死锁
        if ("ROUTINE".equals(kind)) {
            requireBeforeRelease(b, "录入检验结果");
        } else if ("POST_RELEASE".equals(kind) && b.getStatus() == BatchStatus.REJECTED) {
            throw new BizException("批次 " + b.getBatchNo() + " 已判定不合格，不能录入放行后复检");
        }
        // 连续采用供方报告的批数是算出来的，同一供方的录入要串行；这把锁也要在所有普通查询之前。顺序固定是批次 → 供方
        if (b.getPartnerId() != null) {
            partners.lockById(b.getPartnerId()).orElseThrow(() -> BizException.notFound("往来单位"));
        }
        Item item = lookup.item(b.getItemId());
        QualitySpec spec = specs.findFirstByItemIdAndStatus(item.getId(), SpecStatus.EFFECTIVE)
                .orElseThrow(() -> new BizException(item.getName() + " 还没有生效的质量标准，按检验报告编号放行即可"));
        if (req.inspectedDate().isAfter(time.today())) {
            throw new BizException("检验日期不能晚于今天");
        }
        if (b.getMfgDate() != null && req.inspectedDate().isBefore(b.getMfgDate())) {
            throw new BizException("检验日期不能早于生产日期 " + b.getMfgDate());
        }
        String note = blankToNull(req.note());
        if (note == null && inspections.existsByBatchIdAndStatusAndPassedFalse(b.getId(), InspectionStatus.VALID)) {
            throw new BizException("这批已有不合格的检验记录，复检请在备注里写明原因和依据");
        }
        List<QualitySpecLine> specLines = lines.findBySpecIdOrderByLineNo(spec.getId());
        Map<Long, ResultReq> byLine = new HashMap<>();
        for (ResultReq r : req.results()) {
            if (byLine.put(r.lineId(), r) != null) {
                throw new BizException("同一个检测项目填了两次");
            }
        }
        if (!specLines.stream().map(QualitySpecLine::getId).collect(Collectors.toSet()).containsAll(byLine.keySet())) {
            throw new BizException("检测项目不属于现行标准，标准可能刚更新过，请刷新后重填");
        }
        List<String> failed = new ArrayList<>();
        List<BatchInspectionResult> out = new ArrayList<>();
        int fromCoa = 0;
        for (QualitySpecLine l : specLines) {
            ResultReq r = byLine.get(l.getId());
            if (r == null) {
                throw new BizException("请填写“" + l.getName() + "”的结果");
            }
            ResultSource source = r.source() == null ? ResultSource.TEST : r.source();
            if (source == ResultSource.COA) {
                if (!l.isCoaAllowed()) {
                    throw new BizException("“" + l.getName() + "”按标准要每批自检，不能采用供方报告");
                }
                fromCoa++;
            }
            boolean pass = judge(l, r);
            BatchInspectionResult x = new BatchInspectionResult();
            x.setSpecLineId(l.getId());
            x.setValueNum(r.value());
            x.setValueText(blankToNull(r.text()));
            x.setPassed(pass);
            x.setSource(source);
            out.add(x);
            if (!pass) {
                String limits = SpecLimit.text(l.getMinValue(), l.getMaxValue(), l.getUnit());
                failed.add(l.getName() + " " + shown(r, l) + (limits.isEmpty() ? "" : "（标准 " + limits + "）"));
            }
        }
        if (!failed.isEmpty() && note == null) {
            throw new BizException(String.join("、", failed) + " 不合格，请在备注里写明情况");
        }
        String coaNo = blankToNull(req.coaNo());
        if (fromCoa > 0) {
            coaBlocker(b, spec, item).ifPresent(m -> {
                throw new BizException(m);
            });
            if (coaNo == null) {
                throw new BizException("有项目采用供方报告，请填写供方检验报告编号");
            }
            if (!hasSupplierReport(b)) {
                throw new BizException("请先上传供方检验报告：传到这个批次的附件里，采购单或委托单上已有附件的也可以");
            }
        }
        String sampleNote = blankToNull(req.sampleNote());
        if (spec.getSamplingPlan() != null && fromCoa < specLines.size() && sampleNote == null) {
            throw new BizException("标准有取样要求（" + spec.getSamplingPlan() + "），请填写取样情况");
        }
        BatchInspection i = new BatchInspection();
        i.setInspectionNo(docNo.next("QI", time.today()));
        i.setBatchId(b.getId());
        i.setSpecId(spec.getId());
        i.setInspectedDate(req.inspectedDate());
        i.setInspector(currentUser.usernameOrSystem());
        i.setNote(note);
        i.setPassed(failed.isEmpty());
        i.setStatus(InspectionStatus.VALID);
        i.setCreatedAt(time.now());
        i.setSampleNote(sampleNote);
        i.setCoaNo(fromCoa > 0 ? coaNo : null);
        i.setUsedCoa(fromCoa > 0);
        i.setInspectKind(kind);
        inspections.save(i);
        out.forEach(x -> x.setInspectionId(i.getId()));
        results.saveAll(out);
        String detail = item.getName() + "，按 " + spec.getSpecNo() + "（V" + spec.getVersionNo() + "）" + (failed.isEmpty() ? "，全部合格" : "，不合格：" + String.join("、", failed))
                + (fromCoa == 0 ? "" : "，" + fromCoa + " 项采用供方报告 " + coaNo);
        if (!failed.isEmpty()) {
            String description = "批次 " + b.getBatchNo() + " 检验 " + i.getInspectionNo() + " 不合格：" + String.join("、", failed) + "。情况：" + note;
            Deviation d = deviationService.createForInspection(i.getInspectionNo(), b.getId(), req.inspectedDate(), item.getName() + " 批次 " + b.getBatchNo() + " 检验不合格",
                    description.length() <= 1000 ? description : description.substring(0, 1000));
            i.setDeviationId(d.getId());
            inspections.save(i);
            detail += "，偏差 " + d.getDeviationNo();
        }
        audit.log("录入检验结果", b.getBatchNo(), i.getInspectionNo() + "，" + detail);
        return panel(b.getId());
    }

    /** 录错了由 QSO 作废，记录保留，然后重录。放行以后不能作废。 */
    @Transactional
    public Panel voidInspection(Long batchId, Long inspectionId, NoteReq req) {
        Batch b = batches.lockById(batchId).orElseThrow(() -> BizException.notFound("批次"));
        requireBeforeRelease(b, "作废检验记录");
        BatchInspection i = inspections.findById(inspectionId).filter(x -> x.getBatchId().equals(b.getId())).orElseThrow(() -> BizException.notFound("检验记录"));
        if (i.getStatus() != InspectionStatus.VALID) {
            throw new BizException("检验记录 " + i.getInspectionNo() + " 已作废");
        }
        i.setStatus(InspectionStatus.VOID);
        i.setVoidReason(req.note().trim());
        i.setVoidedBy(currentUser.usernameOrSystem());
        inspections.save(i);
        audit.log("作废检验记录", b.getBatchNo(), i.getInspectionNo(), req.note().trim());
        return panel(b.getId());
    }

    private static void requireBeforeRelease(Batch b, String action) {
        if (b.getStatus() != BatchStatus.QUARANTINE && b.getStatus() != BatchStatus.PENDING_RELEASE) {
            throw new BizException("批次 " + b.getBatchNo() + " 当前为" + b.getStatus().getLabel() + "，不能" + action);
        }
    }

    private static boolean judge(QualitySpecLine l, ResultReq r) {
        if (SpecLimit.hasLimits(l.getMinValue(), l.getMaxValue())) {
            if (r.value() == null) {
                throw new BizException("“" + l.getName() + "”有限度（" + SpecLimit.text(l.getMinValue(), l.getMaxValue(), l.getUnit()) + "），请填写实测数值");
            }
            return SpecLimit.within(l.getMinValue(), l.getMaxValue(), r.value());
        }
        if (r.value() == null && (r.text() == null || r.text().isBlank())) {
            throw new BizException("请填写“" + l.getName() + "”的结果");
        }
        if (r.passed() == null) {
            throw new BizException("请判定“" + l.getName() + "”是否合格");
        }
        return r.passed();
    }

    private static String shown(ResultReq r, QualitySpecLine l) {
        String v = r.value() != null ? r.value().stripTrailingZeros().toPlainString() + (l.getUnit() == null ? "" : " " + l.getUnit()) : "";
        return r.text() == null || r.text().isBlank() ? v : (v.isEmpty() ? r.text().trim() : v + " " + r.text().trim());
    }

    private static void requirePending(QualitySpec s, String action) {
        if (s.getStatus() != SpecStatus.PENDING) {
            throw new BizException("标准 " + s.getSpecNo() + " 当前为" + s.getStatus().getLabel() + "，不能" + action);
        }
    }

    private static String shorten(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private List<SpecView> views(List<QualitySpec> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, List<QualitySpecLine>> byspec = lines.findBySpecIdIn(list.stream().map(QualitySpec::getId).toList()).stream().collect(Collectors.groupingBy(QualitySpecLine::getSpecId));
        Map<Long, Item> itemMap = lookup.itemMap();
        return list.stream().map(s -> {
            Item i = itemMap.get(s.getItemId());
            List<LineView> lv = byspec.getOrDefault(s.getId(), List.of()).stream().sorted(java.util.Comparator.comparing(QualitySpecLine::getLineNo))
                    .map(l -> new LineView(l.getId(), l.getLineNo(), l.getName(), l.getMethod(), l.getUnit(), l.getMinValue(), l.getMaxValue(), l.getCriteria(),
                            SpecLimit.text(l.getMinValue(), l.getMaxValue(), l.getUnit()), SpecLimit.hasLimits(l.getMinValue(), l.getMaxValue()), l.isCoaAllowed(), l.isFactoryTest())).toList();
            return new SpecView(s.getId(), s.getSpecNo(), s.getItemId(), i.getCode(), i.getName(), i.getItemType().getLabel(), s.getVersionNo(), s.getStatus(), s.getStatus().getLabel(),
                    s.getChangeNote(), s.getRejectNote(), s.getCreatedBy(), s.getCreatedAt(), s.getApprovedBy(), s.getApprovedAt(), lv, s.getSamplingPlan(), s.getCoaMaxStreak());
        }).toList();
    }

    private List<InspectionView> inspectionViews(List<BatchInspection> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, List<BatchInspectionResult>> byInspection = results.findByInspectionIdIn(list.stream().map(BatchInspection::getId).toList()).stream()
                .collect(Collectors.groupingBy(BatchInspectionResult::getInspectionId));
        Map<Long, QualitySpec> specMap = new HashMap<>();
        specs.findAllById(list.stream().map(BatchInspection::getSpecId).distinct().toList()).forEach(s -> specMap.put(s.getId(), s));
        Map<Long, String> devNos = new HashMap<>();
        deviations.findAllById(list.stream().map(BatchInspection::getDeviationId).filter(java.util.Objects::nonNull).toList()).forEach(d -> devNos.put(d.getId(), d.getDeviationNo()));
        return list.stream().map(i -> {
            QualitySpec s = specMap.get(i.getSpecId());
            return new InspectionView(i.getId(), i.getInspectionNo(), s.getId(), s.getSpecNo(), s.getVersionNo(), i.getInspectedDate(), i.getInspector(), i.getNote(), i.isPassed(),
                    i.getStatus(), i.getStatus().getLabel(), i.getVoidReason(), i.getVoidedBy(), i.getDeviationId(), devNos.get(i.getDeviationId()), i.getCreatedAt(),
                    byInspection.getOrDefault(i.getId(), List.of()).stream().map(r -> new ResultView(r.getSpecLineId(), r.getValueNum(), r.getValueText(), r.isPassed(), r.getSource())).toList(),
                    i.getSampleNote(), i.getCoaNo(), i.getInspectKind());
        }).toList();
    }

    /** 全部检验结果，导出用；from、to 按检验日期过滤，都可以为空。不用页面的查询。 */
    @Transactional(readOnly = true)
    public List<ExportRow> exportRows(LocalDate from, LocalDate to) {
        List<BatchInspection> all = inspections.findAllByOrderByIdAsc().stream()
                .filter(i -> (from == null || !i.getInspectedDate().isBefore(from)) && (to == null || !i.getInspectedDate().isAfter(to))).toList();
        if (all.isEmpty()) {
            return List.of();
        }
        Map<Long, QualitySpec> specMap = new HashMap<>();
        specs.findAllById(all.stream().map(BatchInspection::getSpecId).distinct().toList()).forEach(x -> specMap.put(x.getId(), x));
        Map<Long, List<QualitySpecLine>> linesBySpec = lines.findBySpecIdIn(specMap.keySet()).stream().collect(Collectors.groupingBy(QualitySpecLine::getSpecId));
        Map<Long, List<BatchInspectionResult>> resultsBy = results.findByInspectionIdIn(all.stream().map(BatchInspection::getId).toList()).stream()
                .collect(Collectors.groupingBy(BatchInspectionResult::getInspectionId));
        Map<Long, Batch> batchMap = new HashMap<>();
        batches.findAllById(all.stream().map(BatchInspection::getBatchId).distinct().toList()).forEach(b -> batchMap.put(b.getId(), b));
        Map<Long, String> devNos = new HashMap<>();
        deviations.findAllById(all.stream().map(BatchInspection::getDeviationId).filter(java.util.Objects::nonNull).distinct().toList())
                .forEach(d -> devNos.put(d.getId(), d.getDeviationNo()));
        Map<Long, Item> itemMap = lookup.itemMap();
        Map<Long, Partner> partnerMap = lookup.partnerMap();
        List<ExportRow> out = new ArrayList<>();
        for (BatchInspection i : all) {
            Batch b = batchMap.get(i.getBatchId());
            Item item = itemMap.get(b.getItemId());
            Partner p = b.getPartnerId() == null ? null : partnerMap.get(b.getPartnerId());
            QualitySpec sp = specMap.get(i.getSpecId());
            Map<Long, BatchInspectionResult> rs = resultsBy.getOrDefault(i.getId(), List.of()).stream().collect(Collectors.toMap(BatchInspectionResult::getSpecLineId, r -> r, (x, y) -> x));
            for (QualitySpecLine l : linesBySpec.getOrDefault(sp.getId(), List.of()).stream().sorted(java.util.Comparator.comparing(QualitySpecLine::getLineNo)).toList()) {
                BatchInspectionResult r = rs.get(l.getId());
                String limits = SpecLimit.text(l.getMinValue(), l.getMaxValue(), l.getUnit());
                String shown = r == null ? null : ((r.getValueNum() == null ? "" : r.getValueNum().stripTrailingZeros().toPlainString() + (l.getUnit() == null ? "" : " " + l.getUnit()))
                        + (r.getValueText() == null ? "" : (r.getValueNum() == null ? "" : " ") + r.getValueText())).trim();
                out.add(new ExportRow(i.getInspectionNo(), b.getBatchNo(), item.getCode(), item.getName(), item.getItemType().getLabel(), p == null ? null : p.getName(), b.getExtBatchNo(),
                        sp.getSpecNo() + " V" + sp.getVersionNo(), i.getInspectedDate(), i.getInspector(), i.getSampleNote(), i.getCoaNo(), l.getName(), l.isFactoryTest(), l.getMethod(),
                        limits.isEmpty() ? l.getCriteria() : limits, shown, r == null ? null : r.getSource().getLabel(), r == null ? null : r.isPassed() ? "合格" : "不合格",
                        i.isPassed() ? "合格" : "不合格", i.getStatus().getLabel(), i.getVoidReason(), devNos.get(i.getDeviationId()), i.getNote()));
            }
        }
        return out;
    }
}
