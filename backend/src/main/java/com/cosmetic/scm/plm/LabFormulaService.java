package com.cosmetic.scm.plm;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.NpdStatus;
import com.cosmetic.scm.domain.SupplyMode;
import com.cosmetic.scm.domain.rules.FormulaCost;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterDtos.BomLineReq;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 实验室 100% 分相研发配方管理：支持 A/B/C/D/E 相序、工艺参数、多轮小试迭代，
 * 定版后按目标净含量一键折算转为成品的正式配方草稿（FormulaVersion），解耦研发试样与生产 BOM。
 */
@Service
@RequiredArgsConstructor
public class LabFormulaService {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal TOLERANCE = new BigDecimal("0.01");

    private final LabFormulaRepository formulas;
    private final LabFormulaLineRepository lines;
    private final NpdProjectRepository projects;
    private final FormulaService formulaService;
    private final MasterLookup lookup;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record LineReq(
            @NotBlank(message = "请填写相序（如 A/B/C）") @Size(max = 12) String phase,
            Long itemId,
            @NotBlank(message = "请填写成分或试样原料名称") @Size(max = 200) String ingredientName,
            @NotNull(message = "请填写百分比") @DecimalMin(value = "0.0001", message = "百分比必须大于 0")
            @DecimalMax(value = "100", message = "单项百分比不能超过 100") @Digits(integer = 5, fraction = 4) BigDecimal pct,
            @Size(max = 100) String purpose,
            @Size(max = 300) String note) {
    }

    public record SaveReq(
            @NotBlank(message = "请填写配方名称或说明") @Size(max = 160) String title,
            @Positive @Digits(integer = 9, fraction = 3) BigDecimal targetNetG,
            @Size(max = 2000) String processParams,
            @NotEmpty(message = "至少添加一行成分") @Size(max = 200) List<@Valid @NotNull LineReq> lines) {
    }

    public record PromoteReq(
            @NotBlank(message = "请填写转正式配方的变更说明") @Size(max = 500) String changeNote,
            SupplyMode defaultSupplyMode,
            Long changeId) {
    }

    public record LineView(Long id, int lineNo, String phase, Long itemId, String itemCode, String ingredientName,
                           BigDecimal pct, String purpose, String note) {
    }

    public record FormulaView(Long id, Long projectId, String formulaCode, int roundNo, String title,
                              BigDecimal targetNetG, String processParams, String status, String statusLabel,
                              Long promotedVersionId, BigDecimal totalPct, boolean pctComplete,
                              List<LineView> lines, String createdBy, LocalDateTime createdAt) {
    }

    @Transactional(readOnly = true)
    public List<FormulaView> listByProject(Long projectId) {
        List<LabFormula> list = formulas.findByProjectIdOrderByRoundNoDescIdDesc(projectId);
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, List<LabFormulaLine>> byId = lines.findByLabFormulaIdInOrderByLabFormulaIdAscLineNoAsc(
                list.stream().map(LabFormula::getId).toList())
                .stream().collect(Collectors.groupingBy(LabFormulaLine::getLabFormulaId));
        Map<Long, Item> itemMap = lookup.itemMap();
        return list.stream().map(f -> toView(f, byId.getOrDefault(f.getId(), List.of()), itemMap)).toList();
    }

    @LocksFirst
    @Transactional
    public FormulaView create(Long projectId, SaveReq req) {
        NpdProject p = projects.lockById(projectId).orElseThrow(() -> BizException.notFound("新品项目"));
        if (p.getStatus() != NpdStatus.ACTIVE) {
            throw new BizException("只能在开发中的新品项目里创建实验室研发配方");
        }
        validateLines(req.lines());
        LabFormula f = new LabFormula();
        f.setProjectId(projectId);
        f.setFormulaCode(docNo.next("LF", time.today()));
        f.setRoundNo(formulas.maxRoundNo(projectId) + 1);
        f.setTitle(req.title().trim());
        f.setTargetNetG(req.targetNetG());
        f.setProcessParams(blankToNull(req.processParams()));
        f.setStatus(LabFormula.STATUS_DRAFT);
        f.setCreatedBy(currentUser.usernameOrSystem());
        f.setCreatedAt(time.now());
        formulas.save(f);
        List<LabFormulaLine> saved = saveLines(f.getId(), req.lines());
        audit.log("新建研发配方", p.getProjectNo(), f.getFormulaCode() + " 第 " + f.getRoundNo() + " 轮：" + f.getTitle());
        return toView(f, saved, lookup.itemMap());
    }

    @LocksFirst
    @Transactional
    public FormulaView update(Long projectId, Long id, SaveReq req) {
        LabFormula f = formulas.lockById(id).filter(x -> projectId.equals(x.getProjectId()))
                .orElseThrow(() -> BizException.notFound("研发配方"));
        if (!LabFormula.STATUS_DRAFT.equals(f.getStatus())) {
            throw new BizException("只有草稿状态的研发配方可以修改");
        }
        validateLines(req.lines());
        f.setTitle(req.title().trim());
        f.setTargetNetG(req.targetNetG());
        f.setProcessParams(blankToNull(req.processParams()));
        formulas.save(f);
        lines.deleteByLabFormulaId(f.getId());
        lines.flush();
        List<LabFormulaLine> saved = saveLines(f.getId(), req.lines());
        audit.log("修改研发配方", f.getFormulaCode(), f.getTitle());
        return toView(f, saved, lookup.itemMap());
    }

    @LocksFirst
    @Transactional
    public FormulaView lockFormula(Long projectId, Long id) {
        LabFormula f = formulas.lockById(id).filter(x -> projectId.equals(x.getProjectId()))
                .orElseThrow(() -> BizException.notFound("研发配方"));
        if (!LabFormula.STATUS_DRAFT.equals(f.getStatus())) {
            throw new BizException("当前状态不能锁定");
        }
        List<LabFormulaLine> ls = lines.findByLabFormulaIdOrderByLineNoAsc(f.getId());
        BigDecimal sum = sumPct(ls);
        if (sum.subtract(HUNDRED).abs().compareTo(TOLERANCE) > 0) {
            throw new BizException("百分比合计为 " + sum.stripTrailingZeros().toPlainString() + "%，须等于 100%（±0.01%）才能锁定定版");
        }
        f.setStatus(LabFormula.STATUS_LOCKED);
        formulas.save(f);
        audit.log("锁定研发配方", f.getFormulaCode(), "第 " + f.getRoundNo() + " 轮已定版");
        return toView(f, ls, lookup.itemMap());
    }

    /** 将 100% 实验室配方按净含量一键折算并生成正式成品配方草稿（FormulaVersion）。 */
    @LocksFirst
    @Transactional
    public FormulaService.VersionView promote(Long projectId, Long id, PromoteReq req) {
        NpdProject p = projects.lockById(projectId).orElseThrow(() -> BizException.notFound("新品项目"));
        LabFormula f = formulas.lockById(id).filter(x -> projectId.equals(x.getProjectId()))
                .orElseThrow(() -> BizException.notFound("研发配方"));
        if (p.getFgItemId() == null) {
            throw new BizException("请先在新品项目里关联成品，再转为正式配方草稿");
        }
        if (LabFormula.STATUS_PROMOTED.equals(f.getStatus())) {
            throw new BizException("该轮研发配方已转为正式配方草稿");
        }
        Item fg = lookup.item(p.getFgItemId());
        BigDecimal netG = fg.getNetG() != null ? fg.getNetG() : f.getTargetNetG();
        if (netG == null || netG.signum() <= 0) {
            throw new BizException("成品和研发配方均未填写净含量（g），无法按百分比折算每件用量");
        }
        List<LabFormulaLine> ls = lines.findByLabFormulaIdOrderByLineNoAsc(f.getId());
        BigDecimal sum = sumPct(ls);
        if (sum.subtract(HUNDRED).abs().compareTo(TOLERANCE) > 0) {
            throw new BizException("百分比合计为 " + sum.stripTrailingZeros().toPlainString() + "%，须等于 100% 才能转正式配方");
        }
        SupplyMode mode = req.defaultSupplyMode() == null ? SupplyMode.BRAND : req.defaultSupplyMode();
        Map<Long, Item> itemMap = lookup.itemMap();
        // 合并相同 itemId 的多相序原料（例如水相和中和相均含去离子水）
        Map<Long, BigDecimal> mergedPct = new java.util.LinkedHashMap<>();
        for (LabFormulaLine l : ls) {
            if (l.getItemId() == null) {
                throw new BizException("成分“" + l.getIngredientName() + "”尚未关联主数据原料编码，请先在主数据建码并关联后再转正式配方");
            }
            Item m = itemMap.get(l.getItemId());
            if (m == null || m.getItemType() != ItemType.RM) {
                throw new BizException("成分“" + l.getIngredientName() + "”关联的物料不是原料");
            }
            mergedPct.merge(m.getId(), l.getPct(), BigDecimal::add);
        }
        List<BomLineReq> bomLines = new ArrayList<>();
        for (var e : mergedPct.entrySet()) {
            Item m = itemMap.get(e.getKey());
            BigDecimal qty = FormulaCost.qtyFromPct(e.getValue(), netG, m.getUnit());
            if (qty == null || qty.signum() <= 0) {
                throw new BizException("原料“" + m.getName() + "”单位（" + m.getUnit() + "）无法按净含量 " + netG + "g 折算，或折算用量小于 0.000001");
            }
            bomLines.add(new BomLineReq(m.getId(), qty, mode));
        }
        FormulaService.VersionView created = formulaService.createDraft(fg.getId(),
                new FormulaService.DraftReq(req.changeNote().trim() + "（源自研发配方 " + f.getFormulaCode() + "）", bomLines, req.changeId()));
        f.setStatus(LabFormula.STATUS_PROMOTED);
        f.setPromotedVersionId(created.id());
        formulas.save(f);
        audit.log("研发配方转正式草稿", f.getFormulaCode(), fg.getCode() + " V" + created.versionNo());
        return created;
    }

    private void validateLines(List<LineReq> list) {
        BigDecimal sum = list.stream().map(LineReq::pct).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (sum.compareTo(HUNDRED.add(TOLERANCE)) > 0) {
            throw new BizException("成分百分比合计为 " + sum.setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%，不能超过 100%");
        }
    }

    private List<LabFormulaLine> saveLines(Long formulaId, List<LineReq> reqs) {
        List<LabFormulaLine> out = new ArrayList<>();
        int no = 1;
        for (LineReq r : reqs) {
            LabFormulaLine l = new LabFormulaLine();
            l.setLabFormulaId(formulaId);
            l.setLineNo(no++);
            l.setPhase(r.phase().trim().toUpperCase());
            l.setItemId(r.itemId());
            l.setIngredientName(r.ingredientName().trim());
            l.setPct(r.pct());
            l.setPurpose(blankToNull(r.purpose()));
            l.setNote(blankToNull(r.note()));
            out.add(l);
        }
        return lines.saveAll(out);
    }

    private static BigDecimal sumPct(List<LabFormulaLine> list) {
        return list.stream().map(LabFormulaLine::getPct).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static FormulaView toView(LabFormula f, List<LabFormulaLine> ls, Map<Long, Item> itemMap) {
        BigDecimal sum = sumPct(ls).setScale(4, RoundingMode.HALF_UP);
        boolean ok = sum.subtract(HUNDRED).abs().compareTo(TOLERANCE) <= 0;
        List<LineView> lvs = ls.stream().map(l -> {
            Item m = l.getItemId() == null ? null : itemMap.get(l.getItemId());
            return new LineView(l.getId(), l.getLineNo(), l.getPhase(), l.getItemId(), m == null ? null : m.getCode(),
                    l.getIngredientName(), l.getPct(), l.getPurpose(), l.getNote());
        }).toList();
        String label = switch (f.getStatus()) {
            case LabFormula.STATUS_LOCKED -> "已定版";
            case LabFormula.STATUS_PROMOTED -> "已转正式草稿";
            default -> "草稿";
        };
        return new FormulaView(f.getId(), f.getProjectId(), f.getFormulaCode(), f.getRoundNo(), f.getTitle(),
                f.getTargetNetG(), f.getProcessParams(), f.getStatus(), label, f.getPromotedVersionId(),
                sum, ok, lvs, f.getCreatedBy(), f.getCreatedAt());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
