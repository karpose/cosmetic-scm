package com.cosmetic.scm.plm;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ComplianceDocStatus;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.FormulaStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.rules.FormulaDiff;
import com.cosmetic.scm.domain.rules.SpecFormula;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterDtos.BomLineReq;
import com.cosmetic.scm.master.MasterDtos.BomLineView;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.MasterService;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 配方版本管理。成品的第一版配方在主数据里录入（或批量导入）后待签批；之后的任何修改都要走
 * 草稿 → 提交 → 质量安全负责人签批：原料有变化的，还必须先完成对应版本的备案。首版不要求先备案，上市放行会查。
 * 生效时写入 bom / bom_line，所以补货、成本等读当前 BOM 的模块不受影响；
 * 还没发料的生产单改用新版本，已发料的单子保留当时的版本。
 */
@Service
@RequiredArgsConstructor
public class FormulaService {

    private final com.cosmetic.scm.common.PlmPolicies policies;

    private static final List<FormulaStatus> IN_PROGRESS = List.of(FormulaStatus.DRAFT, FormulaStatus.PENDING);

    private final FormulaVersionRepository versions;
    private final com.cosmetic.scm.master.ItemRepository items;
    private final FormulaLineRepository lines;
    private final ProductFilingRepository filings;
    private final FilingContents filingContents;
    private final ComplianceDocRepository complianceDocs;
    private final MfgOrderRepository orders;
    private final MasterService master;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;
    private final ChangeRequestRepository changeRequests;

    /** 打开后，发起配方变更要先有一项已批准的变更（变更控制）。默认关闭，上线初期不卡住现有流程。 */
    @org.springframework.beans.factory.annotation.Value("${scm.change.require-for-formula:false}")
    private boolean requireChange;

    /** changeId：关联的变更，打开 scm.change.require-for-formula 后必填。 */
    public record DraftReq(@NotBlank(message = "请填写变更内容和原因") @Size(max = 500) String changeNote,
                           @NotEmpty(message = "配方至少要有一行") @Valid List<BomLineReq> lines, Long changeId) {
        public DraftReq(String changeNote, List<BomLineReq> lines) {
            this(changeNote, lines, null);
        }
    }

    public record ApproveReq(@NotBlank(message = "请输入签批密码") String password) {
    }

    public record ApproveFirstReq(@NotEmpty(message = "请选择要签批的配方") @Size(max = 300, message = "一次最多签批 300 个") List<@NotNull(message = "请选择要签批的配方") Long> ids,
                                  @NotBlank(message = "请输入签批密码") String password) {
    }

    /** 待签批的首版配方。content 是逐行的物料和单耗，签批人要看过再签。 */
    public record FirstVersionRow(Long id, String fgCode, String fgName, int versionNo, String content, String createdBy, LocalDateTime createdAt) {
    }

    public record RejectReq(@NotBlank(message = "请填写退回原因") @Size(max = 300) String reason,
                            @NotBlank(message = "请输入签批密码") String password) {
    }

    public record ChangeView(Long itemId, String itemCode, String itemName, String unit, String kind, String kindLabel,
                             BigDecimal oldQty, BigDecimal newQty, boolean affectsFormula) {
    }

    /**
     * needsFiling：相对生效版本改了原料；filingNo：这个版本已完成的备案编号，还没有则为空；
     * firstVersion：这个成品还没有生效过配方；filingLocked：备案已提交或完成，配方行不能再改。
     */
    public record VersionView(Long id, Long fgItemId, String fgCode, String fgName, int versionNo, FormulaStatus status,
                              String statusLabel, String changeNote, String rejectNote, String createdBy,
                              LocalDateTime createdAt, LocalDateTime submittedAt, String approvedBy,
                              LocalDateTime approvedAt, List<BomLineView> lines, List<ChangeView> changes,
                              boolean needsFiling, String filingNo, Long changeId, String changeNo,
                              boolean firstVersion, boolean filingLocked) {

        /** 不能看配方的岗位只知道有哪些版本、什么状态；变更说明里常写用量，一并去掉。 */
        public VersionView withoutFormula() {
            return new VersionView(id, fgItemId, fgCode, fgName, versionNo, status, statusLabel, null, null, createdBy, createdAt, submittedAt,
                    approvedBy, approvedAt, List.of(), List.of(), needsFiling, filingNo, changeId, changeNo, firstVersion, filingLocked);
        }
    }

    public record FormulaSummary(
            int activeFgCount, int effectiveFormulaFgCount, int pendingApprovalCount, int draftCount,
            int filedCount, int submittedFilingCount, int expiringOrExpiredFilingCount) {
    }

    @Transactional(readOnly = true)
    public FormulaSummary summary() {
        java.time.LocalDate today = time.today();
        java.time.LocalDate warnLimit = today.plusDays(FilingService.EXPIRY_WARN_DAYS);
        int activeFg = (int) items.findByItemTypeOrderByCode(ItemType.FG).stream().filter(Item::isActive).count();
        List<FormulaVersion> allVersions = versions.findAll();
        int effFg = (int) allVersions.stream().filter(v -> v.getStatus() == FormulaStatus.EFFECTIVE)
                .map(FormulaVersion::getFgItemId).distinct().count();
        int pending = (int) allVersions.stream().filter(v -> v.getStatus() == FormulaStatus.PENDING).count();
        int draft = (int) allVersions.stream().filter(v -> v.getStatus() == FormulaStatus.DRAFT).count();
        List<ProductFiling> allFilings = filings.findAll();
        int filed = 0, submitted = 0, expiring = 0;
        for (ProductFiling f : allFilings) {
            if (f.getStatus() == FilingStatus.FILED) {
                filed++;
            } else if (f.getStatus() == FilingStatus.SUBMITTED) {
                submitted++;
            }
        }
        // 延续、变更以后，旧的那条到期不算；其他规格看主规格的
        java.util.Set<Long> specs = items.findByMainItemIdIsNotNull().stream().map(Item::getId).collect(Collectors.toSet());
        for (List<ProductFiling> mine : allFilings.stream().filter(f -> !specs.contains(f.getFgItemId())).collect(Collectors.groupingBy(ProductFiling::getFgItemId)).values()) {
            if (ProductRegistrations.current(mine).filter(f -> f.getExpiryDate() != null && !f.getExpiryDate().isAfter(warnLimit)).isPresent()) {
                expiring++;
            }
        }
        return new FormulaSummary(activeFg, effFg, pending, draft, filed, submitted, expiring);
    }

    @Transactional(readOnly = true)
    public List<VersionView> list() {
        return versions.findAllByOrderByIdDesc().stream().map(this::toView).toList();
    }

    @Transactional(readOnly = true)
    public long pendingCount() {
        return versions.findByStatus(FormulaStatus.PENDING).size();
    }

    @Transactional
    public VersionView createDraft(Long fgItemId, DraftReq req) {
        // 关联变更时先锁变更行（事务第一句），和关闭变更互斥：不能一边关闭一边又挂上新的配方版本
        ChangeRequest change = req.changeId() == null ? null : changeRequests.lockById(req.changeId()).orElseThrow(() -> BizException.notFound("变更"));
        if (change == null && (requireChange || policies.enabled("CHANGE_FOR_FORMULA"))) {
            throw new BizException("发起配方变更要先关联一项已批准的变更，请先到“变更控制”提出并批准");
        }
        if (change != null) {
            if (change.getStatus() != com.cosmetic.scm.domain.ChangeStatus.APPROVED) {
                boolean notYet = change.getStatus() == com.cosmetic.scm.domain.ChangeStatus.SUBMITTED || change.getStatus() == com.cosmetic.scm.domain.ChangeStatus.ASSESSED;
                throw new BizException("变更 " + change.getChangeNo() + " 当前为" + change.getStatus().getLabel() + (notYet ? "，批准后才能关联配方" : "，不能再关联配方"));
            }
            if (change.getChangeType() != com.cosmetic.scm.domain.ChangeType.FORMULA && change.getChangeType() != com.cosmetic.scm.domain.ChangeType.MATERIAL) {
                throw new BizException("变更 " + change.getChangeNo() + " 是" + change.getChangeType().getLabel() + "变更，配方只能关联配方或原料变更");
            }
        }
        // 一个成品同时只能有一个进行中的变更：先锁成品行再检查，否则同时发起会建出两个草稿
        items.lockById(fgItemId).orElseThrow(() -> BizException.notFound("成品"));
        Item fg = requireFg(fgItemId);
        if (versions.existsByFgItemIdAndStatusIn(fgItemId, IN_PROGRESS)) {
            throw new BizException(fg.getName() + " 已有一个进行中的配方变更，请先处理完再发起新的");
        }
        master.validateBomLines(fg, req.lines());
        int next = versions.findByFgItemIdOrderByVersionNoDesc(fgItemId).stream()
                .mapToInt(FormulaVersion::getVersionNo).max().orElse(0) + 1;
        FormulaVersion v = new FormulaVersion();
        v.setFgItemId(fgItemId);
        v.setVersionNo(next);
        v.setStatus(FormulaStatus.DRAFT);
        v.setChangeNote(req.changeNote().trim());
        v.setChangeId(change == null ? null : change.getId());
        v.setCreatedBy(currentUser.usernameOrSystem());
        v.setCreatedAt(time.now());
        versions.save(v);
        lines.saveAll(toLines(v, req.lines()));
        audit.log("新建配方变更", fg.getCode() + " V" + next, describe(req.lines()) + (change == null ? "" : "，关联变更 " + change.getChangeNo()), v.getChangeNote());
        return toView(v);
    }

    @Transactional
    public VersionView updateDraft(Long id, DraftReq req) {
        FormulaVersion v = require(id);
        requireStatus(v, FormulaStatus.DRAFT, "修改");
        Item fg = requireFg(v.getFgItemId());
        master.validateBomLines(fg, req.lines());
        List<FormulaLine> next = toLines(v, req.lines());
        // 备案提交后配方就定了：改配方要先撤回备案；已完成备案的要另起一版
        boolean contentChanged = !FormulaDigest.of(next).equals(FormulaDigest.of(linesOf(v)));
        if (contentChanged && filingLocked(v)) {
            throw new BizException(filings.findByFormulaVersionIdAndStatus(v.getId(), FilingStatus.FILED).isEmpty()
                    ? "V" + v.getVersionNo() + " 的备案已提交，配方不能再改。要改请先在“备案登记”撤回这条备案"
                    : "V" + v.getVersionNo() + " 已完成备案，配方不能再改。要改请作废这个版本，重新发起变更并备案");
        }
        // 安全评估、标签等资料是按这个版本的内容做的
        if (contentChanged && complianceDocs.existsByFormulaVersionIdAndStatusIn(v.getId(), List.of(ComplianceDocStatus.PENDING, ComplianceDocStatus.APPROVED))) {
            throw new BizException("V" + v.getVersionNo() + " 已登记安全评估、标签或功效资料，改配方后这些资料就对不上了。请先在“合规资料”退回或作废，再改配方");
        }
        v.setChangeNote(req.changeNote().trim());
        versions.save(v);
        lines.deleteByVersionId(v.getId());
        lines.flush();
        lines.saveAll(next);
        audit.log("修改配方变更", fg.getCode() + " V" + v.getVersionNo(), describe(req.lines()), v.getChangeNote());
        return toView(v);
    }

    @Transactional
    public VersionView submit(Long id) {
        FormulaVersion v = require(id);
        requireStatus(v, FormulaStatus.DRAFT, "提交");
        Item fg = requireFg(v.getFgItemId());
        if (changesOf(v).isEmpty()) {
            throw new BizException("和当前生效版本没有区别，不需要提交");
        }
        master.validateBomLines(fg, reqLines(v));
        v.setStatus(FormulaStatus.PENDING);
        v.setSubmittedAt(time.now());
        v.setRejectNote(null);
        versions.save(v);
        audit.log("提交配方变更", fg.getCode() + " V" + v.getVersionNo(), v.getChangeNote());
        return toView(v);
    }

    /** 质量安全负责人签批生效。提交人不能批准自己的变更；配方合规在这里再校验一次（物料的限用信息可能已变）。 */
    @Transactional
    public VersionView approve(Long id, AppUser signer) {
        FormulaVersion v = require(id);
        makeEffective(v, signer);
        return toView(v);
    }

    /** 上线时一次签批多个成品的首版配方，全部通过才生效。只限首版：配方变更要逐个看变化。 */
    @LocksFirst
    @Transactional
    public int approveFirst(List<Long> ids, AppUser signer) {
        // 按固定顺序先锁住全部版本，再逐个判断
        List<FormulaVersion> locked = ids.stream().distinct().sorted().map(this::require).toList();
        for (FormulaVersion v : locked) {
            Item fg = requireFg(v.getFgItemId());
            if (!isFirst(v)) {
                throw new BizException(fg.getName() + " V" + v.getVersionNo() + " 不是首版配方，请逐个签批");
            }
            try {
                makeEffective(v, signer);
            } catch (BizException e) {
                throw new BizException(fg.getName() + "：" + e.getMessage());
            }
        }
        return locked.size();
    }

    @Transactional(readOnly = true)
    public List<FirstVersionRow> pendingFirst() {
        Map<Long, Item> im = lookup.itemMap();
        List<FormulaVersion> pending = versions.findByStatus(FormulaStatus.PENDING);
        java.util.Set<Long> effective = versions.findByFgItemIdInAndStatus(pending.stream().map(FormulaVersion::getFgItemId).toList(), FormulaStatus.EFFECTIVE)
                .stream().map(FormulaVersion::getFgItemId).collect(Collectors.toSet());
        return pending.stream().filter(v -> !effective.contains(v.getFgItemId())).map(v -> {
            Item fg = im.get(v.getFgItemId());
            String content = linesOf(v).stream().map(l -> {
                Item m = im.get(l.getItemId());
                return m.getName() + " " + l.getQtyPer().stripTrailingZeros().toPlainString() + " " + m.getUnit() + "（" + l.getSupplyMode().getLabel() + "）";
            }).collect(Collectors.joining("；"));
            return new FirstVersionRow(v.getId(), fg.getCode(), fg.getName(), v.getVersionNo(), content, v.getCreatedBy(), v.getCreatedAt());
        }).sorted(java.util.Comparator.comparing(FirstVersionRow::fgCode)).toList();
    }

    private void makeEffective(FormulaVersion v, AppUser signer) {
        requireStatus(v, FormulaStatus.PENDING, "签批");
        // 再锁同一产品的全部规格：和关联规格、其他规格的签批互斥，原料才对得上
        Long mainId = items.findMainItemIdById(v.getFgItemId());
        List<Long> specIds = items.lockProduct(mainId == null ? v.getFgItemId() : mainId);
        if (signer.getUsername().equals(v.getCreatedBy())) {
            throw new BizException(isFirst(v) ? "首版配方不能由录入人本人签批" : "配方变更不能由发起人本人批准");
        }
        Item fg = requireFg(v.getFgItemId());
        List<FormulaDiff.Change> changes = FormulaDiff.diff(toDiffLines(effectiveLines(v.getFgItemId())), toDiffLines(linesOf(v)));
        List<ProductFiling> filed = filings.findByFormulaVersionIdAndStatus(v.getId(), FilingStatus.FILED);
        boolean first = isFirst(v);
        // 首版不要求先备案：普通化妆品上市前备案，上市放行会查备案编号；特殊化妆品没注册的不能下生产单
        // 其他规格的原料照主规格折算，主规格的那一版已经查过
        if (!first && fg.getMainItemId() == null && FormulaDiff.needsFiling(changes)) {
            filed = filed.stream().filter(filingContents::coversFormula).toList();
            if (filed.isEmpty()) {
                throw new BizException("这个版本改了原料，产品配方发生变化，请先在“备案登记”完成 V" + v.getVersionNo()
                        + " 的备案，再签批生效。请办理首次注册备案或包含配方的变更");
            }
        }
        List<FormulaLine> content = linesOf(v);
        if (!filed.isEmpty() && filed.stream().noneMatch(f -> FormulaDigest.matches(f, content))) {
            throw new BizException("V" + v.getVersionNo() + " 的配方和备案审核时的不一致，不能签批。请退回后作废这个版本，按要用的配方重新发起并备案");
        }
        List<BomLineReq> req = reqLines(v);
        master.validateBomLines(fg, req);
        if (fg.getMainItemId() != null) {
            v.setMainVersionId(versions.findFirstByFgItemIdAndStatus(fg.getMainItemId(), FormulaStatus.EFFECTIVE).map(FormulaVersion::getId).orElse(null));
        }
        List<String> moved = activate(v, fg, req, signer);
        audit.log(first ? "首版配方生效" : "配方变更生效", fg.getCode() + " V" + v.getVersionNo(), "签批人 " + signer.getDisplayName()
                + (moved.isEmpty() ? "" : "；未发料的生产单改用新版本：" + String.join("、", moved)), v.getChangeNote());
        if (fg.getMainItemId() == null) {
            for (Long id : specIds) {
                follow(v, fg, lookup.item(id), signer);
            }
        }
    }

    /**
     * 主规格的配方生效后，其他规格的原料照着折算，出一个新版本一起生效；只换了主规格包材的不动。
     * 还没有生效配方的规格不管，它签批首版时会核对原料。
     */
    private void follow(FormulaVersion main, Item mainItem, Item spec, AppUser signer) {
        FormulaVersion now = versions.findFirstByFgItemIdAndStatus(spec.getId(), FormulaStatus.EFFECTIVE).orElse(null);
        if (now == null) {
            return;
        }
        Map<Long, Item> im = lookup.itemMap();
        if (SpecFormula.diff(MasterService.rawQty(master.bomLines(mainItem.getId()), im), mainItem.getNetG(),
                MasterService.rawQty(master.bomLines(spec.getId()), im), spec.getNetG()).isEmpty()) {
            return;
        }
        List<BomLineReq> req = master.specLines(mainItem, spec);
        if (req.stream().anyMatch(l -> l.qtyPer().signum() <= 0)) {
            throw new BizException(spec.getName() + " 按净含量折算后有原料的用量小于 0.000001，请把这种原料的单位改小");
        }
        try {
            master.validateBomLines(spec, req);
        } catch (BizException e) {
            throw new BizException("其他规格 " + spec.getName() + " 不能跟着更新：" + e.getMessage());
        }
        FormulaVersion v = new FormulaVersion();
        v.setFgItemId(spec.getId());
        v.setVersionNo(versions.findByFgItemIdOrderByVersionNoDesc(spec.getId()).stream().mapToInt(FormulaVersion::getVersionNo).max().orElse(0) + 1);
        v.setStatus(FormulaStatus.PENDING);
        String note = "跟随主规格 " + mainItem.getCode() + " V" + main.getVersionNo() + "：" + main.getChangeNote();
        v.setChangeNote(note.length() > 500 ? note.substring(0, 500) : note);
        v.setChangeId(main.getChangeId());
        v.setMainVersionId(main.getId());
        v.setCreatedBy(main.getCreatedBy());
        v.setCreatedAt(time.now());
        v.setSubmittedAt(v.getCreatedAt());
        versions.save(v);
        lines.saveAll(toLines(v, req));
        List<String> moved = activate(v, spec, req, signer);
        audit.log("配方变更生效", spec.getCode() + " V" + v.getVersionNo(), "跟随主规格 " + mainItem.getCode() + " V" + main.getVersionNo() + "，签批人 " + signer.getDisplayName()
                + (moved.isEmpty() ? "" : "；未发料的生产单改用新版本：" + String.join("、", moved)), main.getChangeNote());
    }

    /** 写入当前 BOM，停用上一版，还没发料的生产单改用这一版。返回改了哪些单。 */
    private List<String> activate(FormulaVersion v, Item fg, List<BomLineReq> req, AppUser signer) {
        master.applyBom(fg, req);
        versions.findFirstByFgItemIdAndStatus(v.getFgItemId(), FormulaStatus.EFFECTIVE).ifPresent(old -> {
            old.setStatus(FormulaStatus.RETIRED);
            versions.save(old);
        });
        v.setStatus(FormulaStatus.EFFECTIVE);
        v.setApprovedBy(signer.getDisplayName());
        v.setApprovedAt(time.now());
        versions.save(v);

        List<String> moved = new ArrayList<>();
        for (MfgOrder m : orders.findByStatusIn(List.of(MoStatus.PLANNED))) {
            // 返工单按原来那批的配方，不跟着换
            if (m.getProductId().equals(v.getFgItemId()) && !m.rework()) {
                m.setFormulaVersionId(v.getId());
                orders.save(m);
                moved.add(m.getMoNo());
            }
        }
        return moved;
    }

    @Transactional
    public VersionView reject(Long id, RejectReq req, AppUser signer) {
        FormulaVersion v = require(id);
        requireStatus(v, FormulaStatus.PENDING, "退回");
        v.setStatus(FormulaStatus.DRAFT);
        v.setRejectNote(req.reason().trim());
        versions.save(v);
        audit.log("退回配方变更", lookup.item(v.getFgItemId()).getCode() + " V" + v.getVersionNo(),
                "签批人 " + signer.getDisplayName(), v.getRejectNote());
        return toView(v);
    }

    /** 不做这次变更了。版本号不复用，记录保留。 */
    @Transactional
    public VersionView discard(Long id) {
        FormulaVersion v = require(id);
        requireStatus(v, FormulaStatus.DRAFT, "作废");
        if (!filings.findByFormulaVersionIdAndStatus(id, FilingStatus.SUBMITTED).isEmpty()) {
            throw new BizException("该配方已有提交中的备案，请先撤回备案再作废配方");
        }
        v.setStatus(FormulaStatus.DISCARDED);
        versions.save(v);
        audit.log("作废配方变更", lookup.item(v.getFgItemId()).getCode() + " V" + v.getVersionNo(), v.getChangeNote());
        return toView(v);
    }

    // ---------- 内部 ----------

    /** 这个成品还没有生效过的配方。 */
    private boolean isFirst(FormulaVersion v) {
        return IN_PROGRESS.contains(v.getStatus()) && versions.findFirstByFgItemIdAndStatus(v.getFgItemId(), FormulaStatus.EFFECTIVE).isEmpty();
    }

    private boolean filingLocked(FormulaVersion v) {
        return !filings.findByFormulaVersionIdAndStatus(v.getId(), FilingStatus.SUBMITTED).isEmpty()
                || !filings.findByFormulaVersionIdAndStatus(v.getId(), FilingStatus.FILED).isEmpty();
    }

    private static List<FormulaLine> toLines(FormulaVersion v, List<BomLineReq> req) {
        List<FormulaLine> out = new ArrayList<>();
        int no = 1;
        for (BomLineReq l : req) {
            FormulaLine line = new FormulaLine();
            line.setVersionId(v.getId());
            line.setLineNo(no++);
            line.setItemId(l.itemId());
            line.setQtyPer(l.qtyPer());
            line.setSupplyMode(l.supplyMode());
            line.setRawProfileId(l.rawProfileId());
            out.add(line);
        }
        return out;
    }

    private List<FormulaLine> linesOf(FormulaVersion v) {
        return lines.findByVersionIdOrderByLineNo(v.getId());
    }

    private List<FormulaLine> effectiveLines(Long fgItemId) {
        return versions.findFirstByFgItemIdAndStatus(fgItemId, FormulaStatus.EFFECTIVE)
                .map(this::linesOf).orElse(List.of());
    }

    private List<BomLineReq> reqLines(FormulaVersion v) {
        return linesOf(v).stream().map(l -> new BomLineReq(l.getItemId(), l.getQtyPer(), l.getSupplyMode(), l.getRawProfileId())).toList();
    }

    private List<FormulaDiff.Line> toDiffLines(List<FormulaLine> list) {
        Map<Long, Item> im = lookup.itemMap();
        return list.stream().map(l -> new FormulaDiff.Line(l.getItemId(), l.getQtyPer(), l.getSupplyMode().name(),
                im.get(l.getItemId()).getItemType() == ItemType.RM)).toList();
    }

    /** 草稿和待签批的版本相对当前生效版本的变化；其它状态已成历史，不再比较。 */
    private List<FormulaDiff.Change> changesOf(FormulaVersion v) {
        if (!IN_PROGRESS.contains(v.getStatus())) {
            return List.of();
        }
        return FormulaDiff.diff(toDiffLines(effectiveLines(v.getFgItemId())), toDiffLines(linesOf(v)));
    }

    boolean requiresRefiling(FormulaVersion v) {
        return !isFirst(v) && FormulaDiff.needsFiling(changesOf(v));
    }

    private VersionView toView(FormulaVersion v) {
        Map<Long, Item> im = lookup.itemMap();
        Item fg = im.get(v.getFgItemId());
        List<BomLineView> lineViews = master.checkedViews(fg, reqLines(v), im);
        List<FormulaDiff.Change> changes = changesOf(v);
        List<ChangeView> changeViews = changes.stream().map(c -> {
            Item i = im.get(c.itemId());
            return new ChangeView(i.getId(), i.getCode(), i.getName(), i.getUnit(), c.kind().name(), kindLabel(c.kind()),
                    c.oldQty(), c.newQty(), c.affectsFormula());
        }).toList();
        boolean first = isFirst(v);
        boolean needsFiling = !first && fg.getMainItemId() == null && FormulaDiff.needsFiling(changes);
        String filingNo = ProductRegistrations.current(filings.findByFormulaVersionIdAndStatus(v.getId(), FilingStatus.FILED).stream()
                .filter(f -> !needsFiling || filingContents.coversFormula(f)).toList()).map(ProductFiling::getFilingNo).orElse(null);
        return new VersionView(v.getId(), v.getFgItemId(), fg.getCode(), fg.getName(), v.getVersionNo(), v.getStatus(),
                v.getStatus().getLabel(), v.getChangeNote(), v.getRejectNote(), v.getCreatedBy(), v.getCreatedAt(),
                v.getSubmittedAt(), v.getApprovedBy(), v.getApprovedAt(), lineViews, changeViews,
                needsFiling, filingNo, v.getChangeId(),
                v.getChangeId() == null ? null : changeRequests.findById(v.getChangeId()).map(ChangeRequest::getChangeNo).orElse(null),
                first, IN_PROGRESS.contains(v.getStatus()) && filingLocked(v));
    }

    private static String kindLabel(FormulaDiff.Kind k) {
        return switch (k) {
            case ADDED -> "新增";
            case REMOVED -> "删除";
            case QTY_CHANGED -> "用量变化";
            case SUPPLY_CHANGED -> "供料方式变化";
        };
    }

    private String describe(List<BomLineReq> req) {
        Map<Long, Item> im = lookup.itemMap();
        return req.stream().map(l -> im.get(l.itemId()).getCode() + "×" + l.qtyPer().stripTrailingZeros().toPlainString())
                .collect(Collectors.joining("，"));
    }

    private Item requireFg(Long id) {
        Item fg = lookup.item(id);
        if (fg.getItemType() != ItemType.FG) {
            throw new BizException(fg.getName() + " 不是成品");
        }
        return fg;
    }

    private FormulaVersion require(Long id) {
        return versions.lockById(id).orElseThrow(() -> BizException.notFound("配方版本"));
    }

    private static void requireStatus(FormulaVersion v, FormulaStatus expected, String action) {
        if (v.getStatus() != expected) {
            throw new BizException("V" + v.getVersionNo() + " 当前为" + v.getStatus().getLabel() + "，不能" + action);
        }
    }
}
