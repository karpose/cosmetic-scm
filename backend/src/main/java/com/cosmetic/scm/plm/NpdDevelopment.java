package com.cosmetic.scm.plm;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.*;
import com.cosmetic.scm.domain.*;
import com.cosmetic.scm.master.*;
import com.cosmetic.scm.security.*;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class NpdDevelopment {
    private final NpdWorkRepository work;
    private final NpdTrialRepository trials;
    private final NpdProjectRepository projects;
    private final FormulaVersionRepository versions;
    private final FormulaLineRepository lines;
    private final StabilityStudyRepository studies;
    private final ProductFilingRepository filings;
    private final MasterLookup lookup;
    private final SignatureService signature;
    private final CurrentUser user;
    private final AuditService audit;
    private final TimeProvider time;
    private final JdbcTemplate jdbc;

    public record Plan(@NotNull NpdWork.Kind kind, @NotBlank @Size(max=180) String title,
            @Size(max=80) String ownerName, LocalDate startOn, LocalDate dueOn, Long trialId, Long specProjectId,
            @Positive @Digits(integer=14, fraction=2) BigDecimal amount) {}
    public record Decision(@NotBlank @Size(max=500) String note, @NotNull Boolean accept, String password) {}
    public record Spec(Long id, String code, String name, Long projectId, String projectNo, String status) {}
    public record Board(List<NpdWork> entries, boolean finance, List<Spec> specs, List<Map<String,Object>> history) {}

    @Transactional(readOnly=true)
    public Board board(Long id) {
        NpdProject p = projects.findById(id).orElseThrow(() -> BizException.notFound("项目"));
        List<Spec> specs = new ArrayList<>();
        if (p.getFgItemId() != null) {
            Long main = lookup.item(p.getFgItemId()).productItemId();
            var family = lookup.itemMap().values().stream().filter(i -> main.equals(i.productItemId()) && i.isActive())
                    .sorted(Comparator.comparing(Item::getCode)).toList();
            var linked = projects.findByFgItemIdInAndStatusIn(family.stream().map(Item::getId).toList(),
                    List.of(NpdStatus.ACTIVE,NpdStatus.LAUNCH_REVIEW,NpdStatus.LAUNCHED)).stream()
                    .collect(Collectors.toMap(NpdProject::getFgItemId, x -> x));
            for (Item i : family) {
                var other = linked.get(i.getId());
                specs.add(new Spec(i.getId(), i.getCode(), i.getName(), other == null ? null : other.getId(),
                        other == null ? null : other.getProjectNo(), other == null ? "未关联项目" : other.getStatus().getLabel()));
            }
        }
        boolean finance = PriceAccess.allowed();
        var rows = work.findByProjectIdOrderByIdDesc(id).stream().filter(w -> w.getAmount() == null || finance).toList();
        return new Board(rows, finance, specs, jdbc.queryForList(
                "select action_name as actionName, evidence, signed_by as signedBy, signed_at as signedAt from npd_launch_record where project_id=? order by id desc", id)
                .stream().map(m -> m.entrySet().stream().collect(Collectors.toMap(e -> e.getKey().toLowerCase(Locale.ROOT), Map.Entry::getValue))).toList());
    }

    boolean hasBinding(Long id) {
        return work.findByProjectIdOrderByIdDesc(id).stream().anyMatch(w -> !"RETURNED".equals(w.getState())
                && (w.getKind()==NpdWork.Kind.SAMPLE || w.getKind()==NpdWork.Kind.SPEC));
    }

    private NpdProject active(Long id) {
        var p = projects.lockById(id).orElseThrow(() -> BizException.notFound("项目"));
        if (p.getStatus() != NpdStatus.ACTIVE) throw new BizException("只能在开发中登记或处理");
        return p;
    }

    @Transactional
    public void add(Long id, Plan req) {
        var p = active(id);
        if (req.kind() != NpdWork.Kind.BUDGET && req.kind() != NpdWork.Kind.COST
                && org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication().getAuthorities()
                .stream().noneMatch(a -> Set.of("ROLE_ADMIN","ROLE_MASTER_DATA","ROLE_PRODUCTION","ROLE_QA","ROLE_QSO").contains(a.getAuthority()))) {
            throw new BizException("当前岗位只能登记费用和预算");
        }
        NpdWork w = new NpdWork();
        w.setProjectId(id);
        w.setKind(req.kind());
        w.setTitle(req.title().trim());
        w.setCreatedAt(time.now());
        w.setCreatedBy(user.usernameOrSystem());
        w.setState("OPEN");
        switch (req.kind()) {
            case BUDGET, COST -> {
                if (!PriceAccess.allowed() || req.amount() == null) throw new BizException("需要金额权限并填写正数金额");
                w.setAmount(req.amount());
                w.setState("POSTED");
            }
            case SPEC -> {
                if (req.specProjectId() == null || id.equals(req.specProjectId()) || p.getFgItemId() == null)
                    throw new BizException("请选择其他规格的项目");
                var child = projects.findById(req.specProjectId()).orElseThrow(() -> BizException.notFound("规格项目"));
                if (child.getFgItemId() == null || !p.getFgItemId().equals(lookup.item(child.getFgItemId()).getMainItemId())
                        || child.getFilingType() != p.getFilingType() || child.getStatus() == NpdStatus.CANCELLED)
                    throw new BizException("请选择同一主规格下备案类型一致的项目");
                if (work.findByProjectIdOrderByIdDesc(id).stream().anyMatch(x -> child.getId().equals(x.getSpecProjectId()) && "OPEN".equals(x.getState())))
                    throw new BizException("已纳入该规格");
                w.setTitle(child.getProjectNo()+" · "+lookup.item(child.getFgItemId()).getCode());
                w.setSpecProjectId(child.getId());
            }
            case TASK, MILESTONE, SAMPLE -> {
                if (req.ownerName() == null || req.ownerName().isBlank() || req.startOn() == null || req.dueOn() == null
                        || req.startOn().isAfter(req.dueOn())) throw new BizException("请填写负责人和有效起止日期");
                w.setOwnerName(req.ownerName().trim());
                w.setStartOn(req.startOn());
                w.setDueOn(req.dueOn());
                if (req.kind() == NpdWork.Kind.SAMPLE) {
                    if (req.trialId() == null) throw new BizException("请选择试制记录");
                    var t = trials.findById(req.trialId()).filter(x -> id.equals(x.getProjectId()) && x.getResult() == TrialResult.PASS)
                            .orElseThrow(() -> new BizException("只能送审本项目通过的试制记录"));
                    if (!matches(p, t)) throw new BizException("请按关联成品当前配方重新试制");
                    w.setTrialId(t.getId());
                }
            }
        }
        work.save(w);
        audit.log("研发登记", p.getProjectNo(), w.getKind() + " #" + w.getId());
    }

    private boolean matches(NpdProject p, NpdTrial t) {
        if (t.getFormulaVersionId() == null) return false;
        var v = versions.findById(t.getFormulaVersionId()).orElseThrow();
        return v.getFgItemId().equals(p.getFgItemId()) && v.getStatus() != FormulaStatus.RETIRED
                && FormulaDigest.supports(t.getFormulaDigest(), t.getRecordedAt(), v, FormulaDigest.of(lines.findByVersionIdOrderByLineNo(v.getId())));
    }

    @Transactional
    public void decide(Long id, Long entry, Decision req) {
        var p = active(id);
        var w = work.findById(entry).filter(x -> id.equals(x.getProjectId()) && "OPEN".equals(x.getState()))
                .orElseThrow(() -> new BizException("没有对应的待办"));
        if (w.getKind() == NpdWork.Kind.SPEC && req.accept()) throw new BizException("请在规格项目独立完成上市签批");
        if (w.getKind() != NpdWork.Kind.SPEC && w.getKind() != NpdWork.Kind.SAMPLE && !req.accept()) throw new BizException("任务和里程碑请登记完成");
        String me = user.usernameOrSystem();
        if (w.getKind() == NpdWork.Kind.SAMPLE) {
            if (!org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication().getAuthorities()
                    .stream().anyMatch(a -> a.getAuthority().equals("ROLE_QSO"))) throw new BizException("需要质量安全负责人签批");
            if (req.password() == null || req.password().isBlank()) throw new BizException("请输入签批密码");
            me = signature.verify(req.password()).getUsername();
            var t = trials.findById(w.getTrialId()).orElseThrow();
            if (me.equals(w.getCreatedBy()) || me.equals(t.getRecordedBy())) throw new BizException("试制人和送审人不能签样");
            if (req.accept() && !matches(p,t)) throw new BizException("样品配方已失效，请退回重做");
        }
        w.setState(req.accept() ? "DONE" : "RETURNED");
        w.setDecisionNote(req.note().trim());
        w.setDecidedBy(me);
        w.setDecidedAt(time.now());
        audit.log("研发处理",p.getProjectNo(),w.getKind() + " #" + entry + " " + w.getState(), w.getDecisionNote());
    }

    void appendChecks(NpdProject p, List<NpdService.Check> out) {
        var rows = work.findByProjectIdOrderByIdDesc(p.getId());
        var tasks = rows.stream().filter(w -> w.getKind()==NpdWork.Kind.TASK || w.getKind()==NpdWork.Kind.MILESTONE).toList();
        if (!tasks.isEmpty()) {
            long open = tasks.stream().filter(w -> "OPEN".equals(w.getState())).count();
            out.add(new NpdService.Check("研发计划", open == 0, "未完成 " + open + " 项", null));
        }
        for (var link : rows) {
            if (link.getKind() != NpdWork.Kind.SPEC || !"OPEN".equals(link.getState())) continue;
            var child = projects.findById(link.getSpecProjectId()).orElseThrow();
            boolean same = child.getFgItemId()!=null && p.getFgItemId().equals(lookup.item(child.getFgItemId()).getMainItemId())
                    && link.getTitle().equals(child.getProjectNo()+" · "+lookup.item(child.getFgItemId()).getCode());
            out.add(new NpdService.Check("系列规格 " + child.getProjectNo(), same && child.getStatus()==NpdStatus.LAUNCHED,
                    same ? link.getTitle()+" · "+child.getStatus().getLabel() : "规格关系已变动，请重新核对",null));
        }
        var samples = rows.stream().filter(w -> w.getKind()==NpdWork.Kind.SAMPLE).toList();
        if (!samples.isEmpty()) {
            var last = samples.get(0);
            var t = trials.findById(last.getTrialId()).orElseThrow();
            boolean ok = "DONE".equals(last.getState()) && samples.stream().noneMatch(w -> "OPEN".equals(w.getState()))
                    && matches(p,t) && versions.findById(t.getFormulaVersionId()).orElseThrow().getStatus()==FormulaStatus.EFFECTIVE;
            out.add(new NpdService.Check("样品确认",ok,ok ? t.getTrialNo()+" 已签样" : "请完成所有送审，末轮须按生效配方签样通过",null));
        }
    }

    void snapshot(NpdProject p, String action, List<NpdService.Check> checks) {
        var fg = lookup.item(p.getFgItemId());
        var v = versions.findFirstByFgItemIdAndStatus(fg.getId(),FormulaStatus.EFFECTIVE).orElseThrow();
        var f = ProductRegistrations.current(filings.findByFgItemIdAndStatusOrderByIdDesc(fg.productItemId(), FilingStatus.FILED)).orElseThrow();
        var digest = FormulaDigest.of(lines.findByVersionIdOrderByLineNo(v.getId()));
        var pilots = trials.findByProjectIdOrderByTrialDateDescIdDesc(p.getId()).stream()
                .filter(t -> t.getKind()==TrialKind.PILOT && t.getResult()==TrialResult.PASS && v.getId().equals(t.getFormulaVersionId())
                        && FormulaDigest.supports(t.getFormulaDigest(), t.getRecordedAt(), v, digest)).map(NpdTrial::getTrialNo).toList();
        var support = studies.findByFgItemIdInAndStatusIn(List.of(fg.getId(),fg.productItemId()),List.of(StabilityStudyStatus.APPROVED)).stream()
                .filter(s -> (s.getFormulaVersionId().equals(v.getId()) || s.getFormulaVersionId().equals(v.productVersionId()))
                        && (fg.getShelfMonths()==null || s.getSupportedMonths()>=fg.getShelfMonths()))
                .filter(s -> FormulaDigest.supports(s.getFormulaDigest(),s.getCreatedAt(),versions.findById(s.getFormulaVersionId()).orElseThrow(),
                        FormulaDigest.of(lines.findByVersionIdOrderByLineNo(s.getFormulaVersionId())))).map(StabilityStudy::getStudyNo).toList();
        if (pilots.isEmpty() || support.isEmpty()) throw new BizException("试验依据已变化，请刷新后重试");
        String text = fg.getCode()+" "+fg.getName()+" · 配方 #"+v.getId()+" · 注册备案 #"+f.getId()+" · 执行标准 #"+f.getStandardId()
                +"\n合规资料 "+jdbc.queryForList("select id from compliance_doc where formula_version_id=? and status='APPROVED' order by id",Long.class,v.productVersionId())
                +" · 稳定性 "+support+" · 中试 "+pilots
                +"\n质量标准 "+jdbc.queryForList("select id from quality_spec where item_id=? and status='EFFECTIVE'",Long.class,fg.getId())
                +" · 设计稿 "+jdbc.queryForList("select id from label_artwork where status='APPROVED' and pk_item_id in (select item_id from formula_line where version_id=?)",Long.class,v.getId())
                +"\n"+checks.stream().map(c -> c.title()+" · "+c.detail()).collect(Collectors.joining("\n"));
        jdbc.update("insert into npd_launch_record(project_id,action_name,evidence,signed_by,signed_at) values(?,?,?,?,?)",
                p.getId(), action, text, user.usernameOrSystem(), time.now());
    }
}
