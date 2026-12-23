package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.attachment.AttachmentRepository;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.FieldDiff;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.AppointmentStatus;
import com.cosmetic.scm.domain.DelegationStatus;
import com.cosmetic.scm.domain.LegalRepTitle;
import com.cosmetic.scm.domain.OrgFunction;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;
import com.cosmetic.scm.security.UserRepository;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 组织机构和质量安全责任制（GMP 第四十七、四十九条；检查要点委托生产版第 1、3 项；《企业落实化妆品质量安全主体责任监督管理规定》第四至七、二十四条）。
 * 登记法定代表人（或者主要负责人）、代为履行全面管理的被委托人（授权委托书），以及关键环节的负责部门、负责人、管理人员和书面职责。
 * 只登记不核实身份；授权委托书、营业执照等扫描件传到附件。规则见 docs/PLM-默认规则.md 的“组织机构和质量安全责任制”。
 */
@Service
@RequiredArgsConstructor
public class OrgService {

    /** 一个部门最多登记多少位管理人员（列宽 600）。 */
    public static final int MAX_STAFF = 30;

    private final LegalRepRepository reps;
    private final LegalRepProxyRepository proxies;
    private final OrgDepartmentRepository departments;
    private final UserRepository users;
    private final AttachmentRepository attachments;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record RepReq(@NotNull(message = "请选择法定代表人或主要负责人") LegalRepTitle title, @NotBlank(message = "请填写姓名") @Size(max = 60) String personName,
                         @Size(max = 64) String username, @NotNull(message = "请选择任职日期") LocalDate appointedOn, @Size(max = 300) String note,
                         @NotBlank(message = "请输入签批密码") String password) {
    }

    public record ProxyReq(@NotBlank(message = "请填写被委托人姓名") @Size(max = 60) String personName, @Size(max = 64) String username,
                           @NotBlank(message = "请填写被委托人职务") @Size(max = 60) String jobTitle,
                           @NotBlank(message = "请按授权委托书写明质量管理职责") @Size(max = 500) String duties,
                           @NotBlank(message = "请按授权委托书写明授予的权限") @Size(max = 500) String powers,
                           @NotNull(message = "请选择授权委托书签订日期") LocalDate signedOn, @NotNull(message = "请选择开始日期") LocalDate validFrom,
                           LocalDate validTo) {
    }

    public record NoteReq(@NotBlank(message = "请写明原因") @Size(max = 300) String note) {
    }

    public record DeptReq(@NotBlank(message = "请填写部门名称") @Size(max = 60) String name, @NotEmpty(message = "请至少选一个负责的环节") Set<OrgFunction> functions,
                          @NotBlank(message = "请选择部门负责人") String headUsername, List<String> staffUsernames,
                          @NotBlank(message = "请写明部门的质量安全职责") @Size(max = 1000) String duties, Boolean active) {
    }

    public record RepView(Long id, String repNo, LegalRepTitle title, String titleLabel, String personName, String username, LocalDate appointedOn,
                          String note, AppointmentStatus status, String statusLabel, LocalDate endedOn, String endReason, String createdBy,
                          LocalDateTime createdAt, boolean hasFile) {
    }

    /** state：IN_EFFECT 生效中、NOT_STARTED 未开始、EXPIRED 已到期、REVOKED 已撤销。 */
    public record ProxyView(Long id, String proxyNo, Long legalRepId, String repName, String personName, String username, String jobTitle,
                            String duties, String powers, LocalDate signedOn, LocalDate validFrom, LocalDate validTo, DelegationStatus status,
                            String state, String stateLabel, boolean hasFile, String createdBy, LocalDateTime createdAt, String revokedBy,
                            LocalDateTime revokedAt, String revokeReason) {
    }

    public record Person(String username, String name, boolean usable) {
    }

    public record DeptView(Long id, String name, List<OrgFunction> functions, String functionLabels, Person head, List<Person> staff,
                           String duties, boolean active, String createdBy, LocalDateTime createdAt, String updatedBy, LocalDateTime updatedAt) {
    }

    /** 每个关键环节由哪些在用部门负责。 */
    public record Coverage(OrgFunction function, String label, boolean required, List<String> departments) {
    }

    public record Option(String code, String label) {
    }

    /** problems：法定代表人、被委托人、部门三方面现在缺的，页面和自查第 1、3 项共用。 */
    public record Overview(RepView current, List<RepView> reps, List<ProxyView> proxies, List<DeptView> departments, List<Coverage> coverage,
                           List<String> problems, List<Option> titles, List<Option> functions, List<Option> staff) {
    }

    // ---------- 查询 ----------

    @Transactional(readOnly = true)
    public Overview overview() {
        Map<String, AppUser> userMap = userMap();
        List<RepView> repList = repViews(reps.findAllByOrderByIdDesc());
        RepView current = repList.stream().filter(r -> r.status() == AppointmentStatus.ACTIVE).findFirst().orElse(null);
        List<ProxyView> proxyList = proxyViews(proxies.findAllByOrderByIdDesc());
        List<DeptView> deptList = deptViews(departments.findAllByOrderByActiveDescNameAsc(), userMap);
        List<Coverage> coverage = coverage(deptList);
        List<String> problems = new ArrayList<>(repProblems(current, proxyList));
        problems.addAll(deptProblems(deptList, coverage));
        List<Option> staff = userMap.values().stream().filter(OrgService::usable).sorted(Comparator.comparing(AppUser::getUsername))
                .map(u -> new Option(u.getUsername(), nameOf(u))).toList();
        return new Overview(current, repList, proxyList, deptList, coverage, problems,
                Arrays.stream(LegalRepTitle.values()).map(t -> new Option(t.name(), t.getLabel())).toList(),
                Arrays.stream(OrgFunction.values()).map(f -> new Option(f.name(), f.getLabel() + (f.isRequired() ? "（必须有）" : ""))).toList(), staff);
    }

    /** 自查第 3 项和总览用：在任的法定代表人、生效中的被委托人，以及法定代表人方面缺的。 */
    public record RepCheck(RepView current, List<ProxyView> inEffect, List<String> problems) {
    }

    @Transactional(readOnly = true)
    public RepCheck repCheck() {
        RepView current = reps.findFirstByStatus(AppointmentStatus.ACTIVE).map(r -> repViews(List.of(r)).get(0)).orElse(null);
        List<ProxyView> active = proxyViews(proxies.findByStatus(DelegationStatus.ACTIVE));
        return new RepCheck(current, active.stream().filter(p -> "IN_EFFECT".equals(p.state())).toList(), repProblems(current, active));
    }

    /** 自查第 1 项和总览用：在用部门、关键环节覆盖和部门方面缺的。 */
    public record DeptCheck(List<DeptView> active, List<Coverage> coverage, List<String> problems) {
    }

    @Transactional(readOnly = true)
    public DeptCheck deptCheck() {
        List<DeptView> active = deptViews(departments.findByActiveTrueOrderByNameAsc(), userMap());
        List<Coverage> coverage = coverage(active);
        return new DeptCheck(active, coverage, deptProblems(active, coverage));
    }

    /** 协助履职授权要法定代表人书面同意：授权时取在任的法定代表人。 */
    @Transactional(readOnly = true)
    public java.util.Optional<LegalRep> currentRep() {
        return reps.findFirstByStatus(AppointmentStatus.ACTIVE);
    }

    // ---------- 法定代表人 ----------

    /**
     * 登记在任的法定代表人（或者主要负责人），管理员输入密码。前任自动卸任，前任签的授权委托书一并撤销。
     * 前任只查 id 再加锁，不先读实体；两人同时登记时，没有前任的情况由 open_key 唯一约束兜底。
     */
    @Transactional
    public RepView registerRep(RepReq req) {
        AppUser signer = signature.verify(req.password());
        LocalDate today = time.today();
        if (req.appointedOn().isAfter(today)) {
            throw new BizException("任职日期不能晚于今天");
        }
        String username = linkedUser(req.username());
        String name = req.personName().trim();
        for (Long oldId : reps.findIdsByStatus(AppointmentStatus.ACTIVE)) {
            LegalRep old = reps.lockById(oldId).orElseThrow();
            if (old.getStatus() != AppointmentStatus.ACTIVE) {
                throw new BizException("法定代表人刚刚有变动，请刷新后重试");
            }
            if (req.appointedOn().isBefore(old.getAppointedOn())) {
                throw new BizException("新任的任职日期不能早于前任 " + old.getPersonName() + " 的任职日期 " + old.getAppointedOn());
            }
            end(old, "由 " + name + " 接任");
            reps.saveAndFlush(old);
            audit.log("法定代表人卸任", old.getRepNo(), old.getTitle().getLabel() + " " + old.getPersonName(), old.getEndReason());
        }
        LegalRep r = new LegalRep();
        r.setRepNo(docNo.next("FR", today));
        r.setTitle(req.title());
        r.setPersonName(name);
        r.setUsername(username);
        r.setAppointedOn(req.appointedOn());
        r.setNote(blankToNull(req.note()));
        r.setStatus(AppointmentStatus.ACTIVE);
        r.setOpenKey(AppointmentStatus.ACTIVE.name());
        r.setCreatedBy(signer.getUsername());
        r.setCreatedAt(time.now());
        try {
            reps.saveAndFlush(r);
        } catch (DataIntegrityViolationException e) {
            throw new BizException("法定代表人刚刚有变动，请刷新后重试");
        }
        audit.log("登记法定代表人", r.getRepNo(), r.getTitle().getLabel() + " " + r.getPersonName() + (username == null ? "" : "（账号 " + username + "）")
                + "，" + r.getAppointedOn() + " 任职", r.getNote());
        return repViews(List.of(r)).get(0);
    }

    /** 卸任（没有接任的人时用）。被委托人一并撤销。 */
    @LocksFirst
    @Transactional
    public RepView endRep(Long id, NoteReq req) {
        LegalRep r = reps.lockById(id).orElseThrow(() -> BizException.notFound("法定代表人登记"));
        if (r.getStatus() != AppointmentStatus.ACTIVE) {
            throw new BizException(r.getPersonName() + " 已卸任");
        }
        end(r, req.note().trim());
        reps.save(r);
        audit.log("法定代表人卸任", r.getRepNo(), r.getTitle().getLabel() + " " + r.getPersonName(), r.getEndReason());
        return repViews(List.of(r)).get(0);
    }

    private void end(LegalRep r, String reason) {
        r.setStatus(AppointmentStatus.ENDED);
        r.setOpenKey(null);
        r.setEndedOn(time.today());
        r.setEndReason(reason);
        r.setEndedBy(currentUser.usernameOrSystem());
        for (LegalRepProxy p : proxies.lockByLegalRepIdAndStatus(r.getId(), DelegationStatus.ACTIVE)) {
            revoke(p, cut("法定代表人更换：" + reason));
            proxies.saveAndFlush(p);
            audit.log("撤销法定代表人授权委托", p.getProxyNo(), p.getPersonName(), p.getRevokeReason());
        }
    }

    // ---------- 被委托人 ----------

    /** 登记代为履行全面管理的被委托人。先锁在任的法定代表人，和换人、卸任串行；同一时间只有一位被委托人。 */
    @Transactional
    public ProxyView registerProxy(ProxyReq req) {
        List<Long> ids = reps.findIdsByStatus(AppointmentStatus.ACTIVE);
        if (ids.isEmpty()) {
            throw new BizException("还没有登记法定代表人，请先登记");
        }
        LegalRep rep = reps.lockById(ids.get(0)).orElseThrow();
        if (rep.getStatus() != AppointmentStatus.ACTIVE) {
            throw new BizException("法定代表人刚刚有变动，请刷新后重试");
        }
        List<LegalRepProxy> current = proxies.lockByLegalRepIdAndStatus(rep.getId(), DelegationStatus.ACTIVE);
        if (!current.isEmpty()) {
            throw new BizException("已有生效的被委托人 " + current.get(0).getPersonName() + "（" + current.get(0).getProxyNo() + "），请先撤销再登记");
        }
        LocalDate today = time.today();
        if (req.signedOn().isAfter(today)) {
            throw new BizException("授权委托书签订日期不能晚于今天");
        }
        if (req.signedOn().isBefore(rep.getAppointedOn())) {
            throw new BizException("授权委托书要由在任的" + rep.getTitle().getLabel() + " " + rep.getPersonName() + "签订，签订日期不能早于其任职日期 " + rep.getAppointedOn());
        }
        if (req.validTo() != null && req.validTo().isBefore(req.validFrom())) {
            throw new BizException("结束日期不能早于开始日期");
        }
        if (req.validTo() != null && req.validTo().isBefore(today)) {
            throw new BizException("结束日期不能早于今天，已经到期的授权不用登记");
        }
        LegalRepProxy p = new LegalRepProxy();
        p.setProxyNo(docNo.next("FW", today));
        p.setLegalRepId(rep.getId());
        p.setPersonName(req.personName().trim());
        p.setUsername(linkedUser(req.username()));
        p.setJobTitle(req.jobTitle().trim());
        p.setDuties(req.duties().trim());
        p.setPowers(req.powers().trim());
        p.setSignedOn(req.signedOn());
        p.setValidFrom(req.validFrom());
        p.setValidTo(req.validTo());
        p.setStatus(DelegationStatus.ACTIVE);
        p.setOpenKey(DelegationStatus.ACTIVE.name());
        p.setCreatedBy(currentUser.usernameOrSystem());
        p.setCreatedAt(time.now());
        try {
            proxies.saveAndFlush(p);
        } catch (DataIntegrityViolationException e) {
            throw new BizException("被委托人刚刚有变动，请刷新后重试");
        }
        audit.log("登记法定代表人授权委托", p.getProxyNo(), rep.getPersonName() + " 委托 " + p.getPersonName() + "（" + p.getJobTitle() + "），"
                + p.getValidFrom() + (p.getValidTo() == null ? " 起长期" : " 至 " + p.getValidTo()) + "，" + p.getSignedOn() + " 签订", "职责：" + p.getDuties());
        return proxyViews(List.of(p)).get(0);
    }

    @LocksFirst
    @Transactional
    public ProxyView revokeProxy(Long id, NoteReq req) {
        LegalRepProxy p = proxies.lockById(id).orElseThrow(() -> BizException.notFound("授权委托"));
        if (p.getStatus() != DelegationStatus.ACTIVE) {
            throw new BizException("授权委托 " + p.getProxyNo() + " 已撤销");
        }
        revoke(p, req.note().trim());
        proxies.save(p);
        audit.log("撤销法定代表人授权委托", p.getProxyNo(), p.getPersonName(), p.getRevokeReason());
        return proxyViews(List.of(p)).get(0);
    }

    private void revoke(LegalRepProxy p, String reason) {
        p.setStatus(DelegationStatus.REVOKED);
        p.setOpenKey(null);
        p.setRevokedBy(currentUser.usernameOrSystem());
        p.setRevokedAt(time.now());
        p.setRevokeReason(reason);
    }

    // ---------- 部门和职责 ----------

    @Transactional
    public DeptView createDept(DeptReq req) {
        String name = req.name().trim();
        if (departments.existsByName(name)) {
            throw new BizException("部门 " + name + " 已存在");
        }
        OrgDepartment d = new OrgDepartment();
        d.setActive(req.active() == null || req.active());
        d.setCreatedBy(currentUser.usernameOrSystem());
        d.setCreatedAt(time.now());
        apply(d, req);
        try {
            departments.saveAndFlush(d);
        } catch (DataIntegrityViolationException e) {
            throw new BizException("部门 " + name + " 已存在");
        }
        audit.log("新增部门和职责", d.getName(), "负责 " + functionLabels(parseFunctions(d.getFunctions())) + "，负责人 " + d.getHeadUsername()
                + (d.getStaffUsernames() == null ? "" : "，管理人员 " + d.getStaffUsernames()), d.getDuties());
        return deptViews(List.of(d), userMap()).get(0);
    }

    @LocksFirst
    @Transactional
    public DeptView updateDept(Long id, DeptReq req) {
        OrgDepartment d = departments.lockById(id).orElseThrow(() -> BizException.notFound("部门"));
        if (departments.existsByNameAndIdNot(req.name().trim(), id)) {
            throw new BizException("部门 " + req.name().trim() + " 已存在");
        }
        Map<String, Object> before = fields(d);
        if (req.active() != null) {
            d.setActive(req.active());
        }
        apply(d, req);
        d.setUpdatedBy(currentUser.usernameOrSystem());
        d.setUpdatedAt(time.now());
        departments.save(d);
        String diff = FieldDiff.of(before, fields(d));
        audit.log("修改部门和职责", d.getName(), diff.isEmpty() ? "没有变化" : diff);
        return deptViews(List.of(d), userMap()).get(0);
    }

    private void apply(OrgDepartment d, DeptReq req) {
        AppUser head = users.findByUsername(req.headUsername().trim()).filter(OrgService::usable)
                .orElseThrow(() -> new BizException("部门负责人要选本企业在用的内部账号"));
        Set<String> staff = new LinkedHashSet<>();
        for (String s : req.staffUsernames() == null ? List.<String>of() : req.staffUsernames()) {
            if (s == null || s.isBlank()) {
                continue;
            }
            AppUser u = users.findByUsername(s.trim()).filter(OrgService::usable)
                    .orElseThrow(() -> new BizException("管理人员 " + s.trim() + " 不是本企业在用的内部账号"));
            if (!u.getUsername().equals(head.getUsername())) {
                staff.add(u.getUsername());
            }
        }
        if (staff.size() > MAX_STAFF) {
            throw new BizException("一个部门最多登记 " + MAX_STAFF + " 位管理人员");
        }
        String staffText = staff.isEmpty() ? null : String.join(",", staff);
        if (staffText != null && staffText.length() > 600) {
            throw new BizException("管理人员太多，请分部门登记");
        }
        d.setName(req.name().trim());
        d.setFunctions(req.functions().stream().sorted().map(Enum::name).collect(Collectors.joining(",")));
        d.setHeadUsername(head.getUsername());
        d.setStaffUsernames(staffText);
        d.setDuties(req.duties().trim());
    }

    private static Map<String, Object> fields(OrgDepartment d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("名称", d.getName());
        m.put("负责的环节", functionLabels(parseFunctions(d.getFunctions())));
        m.put("负责人", d.getHeadUsername());
        m.put("管理人员", d.getStaffUsernames());
        m.put("职责", d.getDuties());
        m.put("在用", d.isActive());
        return m;
    }

    // ---------- 核对 ----------

    private List<String> repProblems(RepView current, List<ProxyView> proxyList) {
        List<String> out = new ArrayList<>();
        if (current == null) {
            out.add("还没有登记法定代表人（或者主要负责人）");
        } else if (!current.hasFile()) {
            out.add(current.titleLabel() + " " + current.personName() + " 的登记没有上传任职证明（营业执照或任命文件）");
        }
        proxyList.stream().filter(p -> "IN_EFFECT".equals(p.state()) && !p.hasFile())
                .forEach(p -> out.add("被委托人 " + p.personName() + "（" + p.proxyNo() + "）没有上传授权委托书扫描件"));
        return out;
    }

    private static List<String> deptProblems(List<DeptView> list, List<Coverage> coverage) {
        List<String> out = new ArrayList<>();
        List<DeptView> active = list.stream().filter(DeptView::active).toList();
        if (active.isEmpty()) {
            out.add("还没有登记部门和职责");
            return out;
        }
        coverage.stream().filter(c -> c.required() && c.departments().isEmpty())
                .forEach(c -> out.add("关键环节“" + c.label() + "”没有在用的负责部门"));
        for (DeptView d : active) {
            if (!d.head().usable()) {
                out.add("部门 " + d.name() + " 的负责人账号 " + d.head().username() + " 已停用或不存在");
            }
        }
        return out;
    }

    private static List<Coverage> coverage(List<DeptView> list) {
        List<Coverage> out = new ArrayList<>();
        for (OrgFunction f : OrgFunction.values()) {
            List<String> names = list.stream().filter(d -> d.active() && d.functions().contains(f)).map(DeptView::name).toList();
            out.add(new Coverage(f, f.getLabel(), f.isRequired(), names));
        }
        return out;
    }

    // ---------- 视图和工具 ----------

    private List<RepView> repViews(List<LegalRep> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Set<Long> withFile = Set.copyOf(attachments.findOwnerIdsWithFiles(OwnerType.LEGAL_REP, list.stream().map(LegalRep::getId).toList()));
        return list.stream().map(r -> new RepView(r.getId(), r.getRepNo(), r.getTitle(), r.getTitle().getLabel(), r.getPersonName(), r.getUsername(),
                r.getAppointedOn(), r.getNote(), r.getStatus(), r.getStatus() == AppointmentStatus.ACTIVE ? "在任" : "已卸任", r.getEndedOn(),
                r.getEndReason(), r.getCreatedBy(), r.getCreatedAt(), withFile.contains(r.getId()))).toList();
    }

    private List<ProxyView> proxyViews(List<LegalRepProxy> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        LocalDate today = time.today();
        Set<Long> withFile = Set.copyOf(attachments.findOwnerIdsWithFiles(OwnerType.LEGAL_REP_PROXY, list.stream().map(LegalRepProxy::getId).toList()));
        Map<Long, String> repNames = reps.findAllById(list.stream().map(LegalRepProxy::getLegalRepId).distinct().toList()).stream()
                .collect(Collectors.toMap(LegalRep::getId, LegalRep::getPersonName));
        List<ProxyView> out = new ArrayList<>();
        for (LegalRepProxy p : list) {
            String state = p.getStatus() == DelegationStatus.REVOKED ? "REVOKED"
                    : today.isBefore(p.getValidFrom()) ? "NOT_STARTED"
                    : p.getValidTo() != null && today.isAfter(p.getValidTo()) ? "EXPIRED" : "IN_EFFECT";
            String label = switch (state) {
                case "REVOKED" -> "已撤销";
                case "NOT_STARTED" -> "未开始";
                case "EXPIRED" -> "已到期";
                default -> "生效中";
            };
            out.add(new ProxyView(p.getId(), p.getProxyNo(), p.getLegalRepId(), repNames.get(p.getLegalRepId()), p.getPersonName(), p.getUsername(),
                    p.getJobTitle(), p.getDuties(), p.getPowers(), p.getSignedOn(), p.getValidFrom(), p.getValidTo(), p.getStatus(), state, label,
                    withFile.contains(p.getId()), p.getCreatedBy(), p.getCreatedAt(), p.getRevokedBy(), p.getRevokedAt(), p.getRevokeReason()));
        }
        return out;
    }

    private static List<DeptView> deptViews(List<OrgDepartment> list, Map<String, AppUser> userMap) {
        return list.stream().map(d -> {
            Set<OrgFunction> fs = parseFunctions(d.getFunctions());
            List<Person> staff = d.getStaffUsernames() == null ? List.of()
                    : Arrays.stream(d.getStaffUsernames().split(",")).map(s -> person(s, userMap)).toList();
            return new DeptView(d.getId(), d.getName(), List.copyOf(fs), functionLabels(fs), person(d.getHeadUsername(), userMap), staff, d.getDuties(),
                    d.isActive(), d.getCreatedBy(), d.getCreatedAt(), d.getUpdatedBy(), d.getUpdatedAt());
        }).toList();
    }

    private static Person person(String username, Map<String, AppUser> userMap) {
        AppUser u = userMap.get(username);
        return new Person(username, u == null ? username : nameOf(u), u != null && usable(u));
    }

    public static Set<OrgFunction> parseFunctions(String s) {
        if (s == null || s.isBlank()) {
            return EnumSet.noneOf(OrgFunction.class);
        }
        return Arrays.stream(s.split(",")).map(OrgFunction::valueOf).collect(Collectors.toCollection(() -> EnumSet.noneOf(OrgFunction.class)));
    }

    private static String functionLabels(Set<OrgFunction> fs) {
        return fs.stream().map(OrgFunction::getLabel).collect(Collectors.joining("、"));
    }

    /** 可空：填了就要是本企业在用的内部账号。 */
    private String linkedUser(String username) {
        String u = blankToNull(username);
        if (u == null) {
            return null;
        }
        return users.findByUsername(u).filter(OrgService::usable).map(AppUser::getUsername)
                .orElseThrow(() -> new BizException("账号 " + u + " 不是本企业在用的内部账号，不用系统的可以不选"));
    }

    private static boolean usable(AppUser u) {
        return u.isEnabled() && !u.isPortal();
    }

    private Map<String, AppUser> userMap() {
        return users.findAll().stream().collect(Collectors.toMap(AppUser::getUsername, u -> u, (x, y) -> x));
    }

    private static String nameOf(AppUser u) {
        return u.getDisplayName() == null || u.getDisplayName().isBlank() ? u.getUsername() : u.getDisplayName();
    }

    private static String cut(String s) {
        return s.length() <= 300 ? s : s.substring(0, 300);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
