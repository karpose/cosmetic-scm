package com.cosmetic.scm.plm;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ControlMeasure;
import com.cosmetic.scm.domain.FormulaStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.StandardSection;
import com.cosmetic.scm.domain.StandardStatus;
import com.cosmetic.scm.domain.rules.SpecLimit;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 产品执行的标准（《化妆品注册备案资料管理规定》第三十条，式样附15）。登记一版 → 质量安全负责人签批 → 随注册备案填报后成为现行。
 * 签批后不能改，要改就登记新的一版，再按第四十三条办理变更。
 */
@Service
@RequiredArgsConstructor
public class ProductStandardService {

    private final com.cosmetic.scm.common.PlmPolicies policies;
    private final ChangeRequestRepository processChanges;

    public record ProcessOption(Long id, String changeNo, String title) {}

    @Transactional(readOnly = true)
    public List<ProcessOption> processOptions() {
        return processChanges.findByStatusInOrderById(List.of(com.cosmetic.scm.domain.ChangeStatus.APPROVED)).stream()
                .filter(c -> c.getChangeType() == com.cosmetic.scm.domain.ChangeType.PROCESS)
                .map(c -> new ProcessOption(c.getId(), c.getChangeNo(), c.getTitle())).toList();
    }

    private final ProductStandardRepository standards;
    private final ProductStandardIngredientRepository ingredients;
    private final ProductStandardLineRepository lines;
    private final ProductStandards checks;
    private final FormulaVersionRepository versions;
    private final ProductFilingRepository filings;
    private final ItemRepository items;
    private final MasterLookup lookup;
    private final SignatureService signature;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record IngredientReq(@NotNull(message = "请选择原料") Long itemId, @NotBlank(message = "请填写每种原料的使用目的") @Size(max = 100) String purpose) {
    }

    public record LineReq(@NotNull(message = "请选择指标类别") StandardSection section, @NotBlank(message = "请填写指标项目") @Size(max = 60) String name,
                          @Digits(integer = 14, fraction = 4, message = "下限最多 4 位小数") BigDecimal minValue,
                          @Digits(integer = 14, fraction = 4, message = "上限最多 4 位小数") BigDecimal maxValue, @Size(max = 20) String unit,
                          @Size(max = 200) String criteria, @Size(max = 5) List<@NotNull ControlMeasure> measures, @Size(max = 500) String remark) {
    }

    public record CreateReq(@NotNull(message = "请选择产品") Long fgItemId, @NotNull(message = "请选择配方版本") Long formulaVersionId,
                            @NotEmpty(message = "请填写全成分和使用目的") @Size(max = 200) List<@Valid @NotNull IngredientReq> ingredients,
                            @NotBlank(message = "请填写生产工艺简述") @Size(max = 4000) String processSummary,
                            @NotEmpty(message = "请填写感官指标、微生物和理化指标") @Size(max = 60, message = "指标最多 60 项") List<@Valid @NotNull LineReq> lines,
                            @NotBlank(message = "请填写使用方法") @Size(max = 1000) String usageMethod, @Size(max = 1000) String warnings,
                            @NotBlank(message = "请填写贮存条件") @Size(max = 500) String storageCondition,
                            @NotNull(message = "请填写使用期限（月）") @Min(value = 1, message = "使用期限至少 1 个月") @Max(value = 120, message = "使用期限最多 120 个月") Integer shelfMonths,
                            @Size(max = 200) String shelfNote, @NotBlank(message = "请写明制定或修改的原因") @Size(max = 300) String changeNote) {
    }

    public record ApproveReq(@NotBlank(message = "请输入签批密码") String password) {
    }

    public record NoteReq(@NotBlank(message = "请写明原因") @Size(max = 300) String note) {
    }

    public record IngredientView(Long itemId, String name, String purpose) {
    }

    public record LineView(StandardSection section, String sectionLabel, String name, BigDecimal minValue, BigDecimal maxValue, String unit, String criteria,
                           String limitText, List<ControlMeasure> measures, String measuresText, String remark) {
    }

    /** standardNo：产品执行的标准编号，和注册证、备案编号一致，还没有编号时为空；current：现行注册备案填报的就是这一版。 */
    public record StandardView(Long id, Long fgItemId, String fgCode, String fgName, String standardNo, int versionNo, boolean current, Long formulaVersionId, Integer formulaVersionNo,
                               StandardStatus status, String statusLabel, List<IngredientView> ingredients, String processSummary, List<LineView> lines, String usageMethod,
                               String warnings, String storageCondition, Integer shelfMonths, String shelfNote, String changeNote, String rejectNote,
                               String createdBy, LocalDateTime createdAt, String signedBy, LocalDateTime signedAt, Long changeId) {
    }

    @Transactional(readOnly = true)
    public List<StandardView> versionsOf(Long fgItemId) {
        return views(standards.findByFgItemIdOrderByVersionNoDesc(lookup.item(fgItemId).productItemId()));
    }

    @Transactional(readOnly = true)
    public StandardView get(Long id) {
        return views(List.of(standards.findById(id).orElseThrow(() -> BizException.notFound("产品执行的标准")))).get(0);
    }

    @Transactional(readOnly = true)
    public List<StandardView> exportRows() {
        return views(standards.findAllByOrderByFgItemIdAscVersionNoAsc());
    }

    /** 同一产品同时只能有一版待签批，先锁成品再查重。 */
    @LocksFirst
    @Transactional
    public StandardView create(CreateReq req) {
        return create(req,null);
    }

    @LocksFirst
    @Transactional
    public StandardView create(CreateReq req, Long changeId) {
        if (changeId != null) {
            processChanges.lockById(changeId).filter(c -> c.getChangeType() == com.cosmetic.scm.domain.ChangeType.PROCESS
                    && c.getStatus() == com.cosmetic.scm.domain.ChangeStatus.APPROVED)
                    .orElseThrow(() -> new BizException("请关联实施中的工艺变更"));
        }
        Item fg = items.lockById(req.fgItemId()).orElseThrow(() -> BizException.notFound("成品"));
        if (fg.getItemType() != ItemType.FG) {
            throw new BizException(fg.getName() + " 不是成品");
        }
        if (fg.getMainItemId() != null) {
            throw new BizException(fg.getName() + " 是其他规格，执行的标准请登记在主规格 " + lookup.item(fg.getMainItemId()).getName() + " 上，几个规格共用");
        }
        standards.findFirstByFgItemIdAndStatusOrderByVersionNoDesc(fg.getId(), StandardStatus.PENDING).ifPresent(p -> {
            throw new BizException(fg.getName() + " 第 " + p.getVersionNo() + " 版还在待签批，签批或退回后再登记新的一版");
        });
        FormulaVersion v = versions.findById(req.formulaVersionId()).filter(x -> x.getFgItemId().equals(fg.getId()))
                .orElseThrow(() -> new BizException("配方版本不属于 " + fg.getName()));
        if (v.getStatus() == FormulaStatus.DISCARDED) {
            throw new BizException("配方 V" + v.getVersionNo() + " 已作废，请选择别的版本");
        }
        List<Item> raw = checks.rawMaterials(v.getId());
        Map<Long, String> purposes = purposes(req.ingredients(), raw, v);
        requireLines(req.lines());
        if (changeId == null && policies.enabled("CHANGE_FOR_PROCESS") && standards
                .findFirstByFgItemIdAndStatusOrderByVersionNoDesc(fg.getId(), StandardStatus.APPROVED)
                .filter(old -> !old.getProcessSummary().equals(req.processSummary().trim())).isPresent()) {
            throw new BizException("生产工艺改版需要关联实施中的工艺变更");
        }
        ProductStandard s = new ProductStandard();
        s.setChangeId(changeId);
        if (changeId != null) audit.log("关联工艺变更",fg.getCode(),"变更 #" + changeId);
        s.setFgItemId(fg.getId());
        s.setVersionNo(standards.maxVersion(fg.getId()) + 1);
        s.setFormulaVersionId(v.getId());
        s.setStatus(StandardStatus.PENDING);
        s.setProcessSummary(req.processSummary().trim());
        s.setUsageMethod(req.usageMethod().trim());
        s.setWarnings(blankToNull(req.warnings()));
        s.setStorageCondition(req.storageCondition().trim());
        s.setShelfMonths(req.shelfMonths());
        s.setShelfNote(blankToNull(req.shelfNote()));
        s.setChangeNote(req.changeNote().trim());
        s.setCreatedBy(currentUser.usernameOrSystem());
        s.setCreatedAt(time.now());
        standards.save(s);
        int n = 1;
        for (Item i : raw) {
            ProductStandardIngredient x = new ProductStandardIngredient();
            x.setStandardId(s.getId());
            x.setLineNo(n++);
            x.setItemId(i.getId());
            x.setName(i.getName());
            x.setPurpose(purposes.get(i.getId()).trim());
            ingredients.save(x);
        }
        n = 1;
        for (LineReq l : req.lines().stream().sorted(java.util.Comparator.comparing(LineReq::section)).toList()) {
            ProductStandardLine x = new ProductStandardLine();
            x.setStandardId(s.getId());
            x.setLineNo(n++);
            x.setSection(l.section());
            x.setName(l.name().trim());
            x.setMinValue(l.minValue());
            x.setMaxValue(l.maxValue());
            x.setUnit(blankToNull(l.unit()));
            x.setCriteria(blankToNull(l.criteria()));
            x.setMeasures(l.measures() == null || l.measures().isEmpty() ? null : l.measures().stream().distinct().map(Enum::name).collect(Collectors.joining(",")));
            x.setRemark(blankToNull(l.remark()));
            lines.save(x);
        }
        audit.log("登记产品执行的标准", fg.getCode(), "第 " + s.getVersionNo() + " 版，配方 V" + v.getVersionNo() + "，" + raw.size() + " 种原料，" + req.lines().size() + " 项指标，使用期限 "
                + s.getShelfMonths() + " 个月", s.getChangeNote());
        return views(List.of(s)).get(0);
    }

    /** 全成分照配方列，每种原料都要写使用目的，不能多也不能少。 */
    private static Map<Long, String> purposes(List<IngredientReq> req, List<Item> raw, FormulaVersion v) {
        Map<Long, String> out = req.stream().collect(Collectors.toMap(IngredientReq::itemId, IngredientReq::purpose, (a, b) -> a));
        Set<Long> need = raw.stream().map(Item::getId).collect(Collectors.toSet());
        if (!out.keySet().equals(need) || req.size() != need.size()) {
            throw new BizException("全成分要和配方 V" + v.getVersionNo() + " 的 " + need.size() + " 种原料一致，请重新选择配方版本带出");
        }
        return out;
    }

    private static void requireLines(List<LineReq> list) {
        for (StandardSection section : StandardSection.values()) {
            if (list.stream().noneMatch(l -> l.section() == section)) {
                throw new BizException("请至少填一项" + section.getLabel());
            }
        }
        Set<String> names = new HashSet<>();
        for (LineReq l : list) {
            String name = l.name().trim();
            if (!names.add(name)) {
                throw new BizException("指标“" + name + "”重复了");
            }
            if (l.minValue() != null && l.maxValue() != null && l.minValue().compareTo(l.maxValue()) > 0) {
                throw new BizException("指标“" + name + "”的下限大于上限");
            }
            if (!SpecLimit.hasLimits(l.minValue(), l.maxValue()) && blankToNull(l.criteria()) == null) {
                throw new BizException("请填写“" + name + "”的指标：有限量要求的填上下限，其他的写明要求");
            }
            if (l.section() == StandardSection.MICRO_CHEM && (l.measures() == null || l.measures().isEmpty())) {
                throw new BizException("请给“" + name + "”选至少一项质量管理措施");
            }
            if (l.measures() != null && l.measures().contains(ControlMeasure.OTHER) && blankToNull(l.remark()) == null) {
                throw new BizException("“" + name + "”选了其他措施，请在简要说明里写明");
            }
        }
    }

    @LocksFirst
    @Transactional
    public StandardView approve(Long id, ApproveReq req) {
        ProductStandard s = pending(id, "签批");
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(s.getCreatedBy())) {
            throw new BizException("签批人不能是登记人");
        }
        // 登记以后草稿配方可能又改过
        FormulaVersion v = versions.findById(s.getFormulaVersionId()).orElseThrow();
        Set<Long> now = checks.rawMaterials(v.getId()).stream().map(Item::getId).collect(Collectors.toSet());
        if (v.getStatus() == FormulaStatus.DISCARDED || !now.equals(ingredients.findByStandardIdInOrderByStandardIdAscLineNoAsc(List.of(id)).stream()
                .map(ProductStandardIngredient::getItemId).collect(Collectors.toSet()))) {
            throw new BizException("配方 V" + v.getVersionNo() + (v.getStatus() == FormulaStatus.DISCARDED ? " 已作废" : " 的原料改过") + "，全成分对不上了，请退回后重新登记");
        }
        s.setStatus(StandardStatus.APPROVED);
        s.setSignedBy(signer.getUsername());
        s.setSignedAt(time.now());
        standards.save(s);
        audit.log("签批产品执行的标准", lookup.item(s.getFgItemId()).getCode(), "第 " + s.getVersionNo() + " 版");
        return views(List.of(s)).get(0);
    }

    @LocksFirst
    @Transactional
    public StandardView reject(Long id, NoteReq req) {
        ProductStandard s = pending(id, "退回");
        s.setStatus(StandardStatus.REJECTED);
        s.setRejectNote(req.note().trim());
        standards.save(s);
        audit.log("退回产品执行的标准", lookup.item(s.getFgItemId()).getCode(), "第 " + s.getVersionNo() + " 版", s.getRejectNote());
        return views(List.of(s)).get(0);
    }

    private ProductStandard pending(Long id, String action) {
        ProductStandard s = standards.lockById(id).orElseThrow(() -> BizException.notFound("产品执行的标准"));
        if (s.getStatus() != StandardStatus.PENDING) {
            throw new BizException("这一版" + s.getStatus().getLabel() + "，不能" + action);
        }
        return s;
    }

    private List<StandardView> views(List<ProductStandard> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        List<Long> ids = list.stream().map(ProductStandard::getId).toList();
        Set<Long> fgIds = list.stream().map(ProductStandard::getFgItemId).collect(Collectors.toSet());
        Map<Long, Item> im = items.findAllById(fgIds).stream().collect(Collectors.toMap(Item::getId, Function.identity()));
        Map<Long, Integer> versionNos = versions.findAllById(list.stream().map(ProductStandard::getFormulaVersionId).distinct().toList()).stream()
                .collect(Collectors.toMap(FormulaVersion::getId, FormulaVersion::getVersionNo));
        Set<Long> current = filings.findAllById(ProductRegistrations.of(filings, fgIds, time.today()).values().stream().map(ProductRegistrations.Status::filingId)
                .filter(Objects::nonNull).toList()).stream().map(ProductFiling::getStandardId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, List<IngredientView>> ing = ingredients.findByStandardIdInOrderByStandardIdAscLineNoAsc(ids).stream().collect(Collectors.groupingBy(ProductStandardIngredient::getStandardId,
                Collectors.mapping(x -> new IngredientView(x.getItemId(), x.getName(), x.getPurpose()), Collectors.toList())));
        Map<Long, List<LineView>> ls = lines.findByStandardIdInOrderByStandardIdAscLineNoAsc(ids).stream().collect(Collectors.groupingBy(ProductStandardLine::getStandardId,
                Collectors.mapping(ProductStandardService::line, Collectors.toList())));
        return list.stream().map(s -> {
            Item fg = im.get(s.getFgItemId());
            return new StandardView(s.getId(), fg.getId(), fg.getCode(), fg.getName(), fg.getFilingNo(), s.getVersionNo(), current.contains(s.getId()), s.getFormulaVersionId(),
                    versionNos.get(s.getFormulaVersionId()), s.getStatus(), s.getStatus().getLabel(), ing.getOrDefault(s.getId(), List.of()), s.getProcessSummary(),
                    ls.getOrDefault(s.getId(), List.of()), s.getUsageMethod(), s.getWarnings(), s.getStorageCondition(), s.getShelfMonths(), s.getShelfNote(), s.getChangeNote(),
                    s.getRejectNote(), s.getCreatedBy(), s.getCreatedAt(), s.getSignedBy(), s.getSignedAt(), s.getChangeId());
        }).toList();
    }

    private static LineView line(ProductStandardLine l) {
        List<ControlMeasure> m = ProductStandards.measures(l);
        String limits = SpecLimit.text(l.getMinValue(), l.getMaxValue(), l.getUnit());
        String text = l.getCriteria() == null ? limits : limits.isEmpty() ? l.getCriteria() : limits + "，" + l.getCriteria();
        return new LineView(l.getSection(), l.getSection().getLabel(), l.getName(), l.getMinValue(), l.getMaxValue(), l.getUnit(), l.getCriteria(), text, m,
                m.stream().map(ControlMeasure::getLabel).collect(Collectors.joining("、")), l.getRemark());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
