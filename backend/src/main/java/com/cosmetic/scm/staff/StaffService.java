package com.cosmetic.scm.staff;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.FieldDiff;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.rules.StaffHealthRule;
import com.cosmetic.scm.qms.OrgDepartment;
import com.cosmetic.scm.qms.OrgDepartmentRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.UserRepository;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 从业人员档案和健康检查（GMP 第十一条；检查要点委托生产版第 11 项第 4 点）。
 * 谁“直接从事化妆品生产活动”由质量部认定，系统不按岗位猜。健康检查只记结论不记病名，登记后不能改，录错写原因作废；
 * 档案不提供删除，满足至少保存 3 年。只给管理员和质量部门（Capability.VIEW_STAFF_FILE）。
 */
@Service
@RequiredArgsConstructor
public class StaffService {

    private final StaffMemberRepository staff;
    private final HealthCheckRepository checks;
    private final TrainingAttendeeRepository attendees;
    private final TrainingSessionRepository sessions;
    private final OrgDepartmentRepository departments;
    private final UserRepository users;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record StaffReq(@NotBlank(message = "请填写工号") @Size(max = 32, message = "工号最多 32 字") String staffNo,
                           @NotBlank(message = "请填写姓名") @Size(max = 60, message = "姓名最多 60 字") String name,
                           @Size(max = 64) String username, Long departmentId,
                           @NotBlank(message = "请填写岗位") @Size(max = 60, message = "岗位最多 60 字") String postName,
                           @NotNull(message = "请选择是否直接从事化妆品生产活动") Boolean directProduction,
                           @NotNull(message = "请选择入职日期") LocalDate hiredOn, @NotNull(message = "请选择上岗日期") LocalDate postSince) {
    }

    public record LeaveReq(@NotNull(message = "请选择离职日期") LocalDate leftOn, @Size(max = 300, message = "说明最多 300 字") String reason) {
    }

    public record RejoinReq(@NotNull(message = "请选择重新上岗日期") LocalDate postSince) {
    }

    public record HealthReq(@NotNull(message = "请选择检查日期") LocalDate checkedOn, LocalDate validUntil,
                            @NotBlank(message = "请填写检查机构") @Size(max = 100, message = "检查机构最多 100 字") String institution,
                            @Size(max = 60, message = "健康证明编号最多 60 字") String certNo,
                            @NotNull(message = "请选择检查结论") Boolean fit,
                            @Size(max = 500, message = "岗位安排最多 500 字") String handling) {
    }

    public record VoidReq(@NotBlank(message = "请填写作废原因") @Size(max = 500, message = "作废原因最多 500 字") String reason) {
    }

    public record StaffView(Long id, String staffNo, String name, String username, Long departmentId, String departmentName, String postName,
                            boolean directProduction, LocalDate hiredOn, LocalDate postSince, LocalDate leftOn, String leaveReason,
                            StaffHealthRule.State health, String healthLabel, LocalDate checkedOn, LocalDate validUntil, LocalDate postPassedOn,
                            boolean postPassedLate) {
    }

    public record HealthView(Long id, Long staffId, LocalDate checkedOn, LocalDate validUntil, String institution, String certNo, boolean fit,
                             String handling, String createdBy, LocalDateTime createdAt, String voidReason, String voidedBy, LocalDateTime voidedAt) {
    }

    public record TrainingView(String sessionNo, LocalDate trainedOn, String kindLabel, String categoryLabel, String topic, String content,
                               String methodLabel, java.math.BigDecimal hours, String targetPost, Boolean passed, String score, boolean voided) {
    }

    public record Option(String code, String label) {
    }

    public record DeptOption(Long id, String name) {
    }

    /** healthProblems：没有记录、过期、结论不宜仍标为直接从事生产的人数；postMissing：没有现岗位考核合格记录的人数。都只算在职。 */
    public record Overview(List<StaffView> staff, long healthProblems, long healthDueSoon, long postMissing, List<DeptOption> departments,
                           List<Option> accounts, List<String> posts) {
    }

    public record Detail(StaffView staff, List<HealthView> healthChecks, List<TrainingView> trainings) {
    }

    // ---------- 查询 ----------

    @Transactional(readOnly = true)
    public Overview overview() {
        List<StaffView> list = views(staff.findAllByOrderByStaffNoAsc());
        List<StaffView> active = list.stream().filter(s -> s.leftOn() == null).toList();
        return new Overview(list, active.stream().filter(s -> s.health().problem()).count(),
                active.stream().filter(s -> s.health() == StaffHealthRule.State.DUE_SOON).count(),
                active.stream().filter(s -> s.postPassedOn() == null).count(),
                departments.findByActiveTrueOrderByNameAsc().stream().map(d -> new DeptOption(d.getId(), d.getName())).toList(),
                users.enabledInternalCandidates().stream().filter(u -> !u.isPortal()).sorted(Comparator.comparing(AppUser::getUsername))
                        .map(u -> new Option(u.getUsername(), u.getDisplayName())).toList(),
                list.stream().map(StaffView::postName).distinct().sorted().toList());
    }

    @Transactional(readOnly = true)
    public Detail detail(Long id) {
        StaffMember s = staff.findById(id).orElseThrow(StaffService::staffNotFound);
        List<TrainingAttendee> mine = attendees.findByStaff(id);
        Map<Long, TrainingSession> byId = sessions.findAllById(mine.stream().map(TrainingAttendee::getSessionId).toList()).stream()
                .collect(Collectors.toMap(TrainingSession::getId, Function.identity()));
        List<TrainingView> trainings = mine.stream().map(a -> {
            TrainingSession t = byId.get(a.getSessionId());
            return new TrainingView(t.getSessionNo(), t.getTrainedOn(), t.getKind().getLabel(), t.getCategory().getLabel(), t.getTopic(), t.getContent(),
                    t.getMethod().getLabel(), t.getHours(), t.getTargetPost(), a.getPassed(), a.getScore(), t.getVoidedAt() != null);
        }).toList();
        return new Detail(views(List.of(s)).get(0), checks.findByStaffIdOrderByCheckedOnDescIdDesc(id).stream().map(StaffService::view).toList(), trainings);
    }

    @Transactional(readOnly = true)
    public List<StaffView> exportStaff() {
        return views(staff.findAllByOrderByStaffNoAsc());
    }

    /** 导出一行：检查记录和人员。 */
    public record HealthRow(StaffMember staff, HealthView check) {
    }

    @Transactional(readOnly = true)
    public List<HealthRow> exportHealth(LocalDate from, LocalDate to) {
        List<HealthCheck> list = checks.findByCheckedOnBetweenOrderByCheckedOnDescIdDesc(from == null ? LocalDate.of(1000, 1, 1) : from, to == null ? time.today() : to);
        Map<Long, StaffMember> byId = staff.findAllById(list.stream().map(HealthCheck::getStaffId).distinct().toList()).stream()
                .collect(Collectors.toMap(StaffMember::getId, Function.identity()));
        return list.stream().map(c -> new HealthRow(byId.get(c.getStaffId()), view(c))).toList();
    }

    // ---------- 人员 ----------

    @Transactional
    public StaffView create(StaffReq req) {
        String no = req.staffNo().trim();
        if (staff.existsByStaffNo(no)) {
            throw new BizException("工号 " + no + " 已存在");
        }
        StaffMember s = new StaffMember();
        apply(s, req);
        s.setCreatedBy(currentUser.usernameOrSystem());
        s.setCreatedAt(time.now());
        save(s);
        audit.log("登记从业人员", s.getStaffNo(), s.getName() + "，岗位 " + s.getPostName() + (s.isDirectProduction() ? "（直接从事生产活动）" : "")
                + "，" + s.getPostSince() + " 上岗");
        return views(List.of(s)).get(0);
    }

    @LocksFirst
    @Transactional
    public StaffView update(Long id, StaffReq req) {
        StaffMember s = lock(id);
        requireActive(s);
        if (staff.existsByStaffNoAndIdNot(req.staffNo().trim(), id)) {
            throw new BizException("工号 " + req.staffNo().trim() + " 已存在");
        }
        Map<String, Object> before = fields(s);
        apply(s, req);
        s.setUpdatedBy(currentUser.usernameOrSystem());
        s.setUpdatedAt(time.now());
        save(s);
        String diff = FieldDiff.of(before, fields(s));
        audit.log("修改从业人员", s.getStaffNo(), diff.isEmpty() ? "没有变化" : diff);
        return views(List.of(s)).get(0);
    }

    @LocksFirst
    @Transactional
    public StaffView leave(Long id, LeaveReq req) {
        StaffMember s = lock(id);
        requireActive(s);
        if (req.leftOn().isBefore(s.getHiredOn())) {
            throw new BizException("离职日期不能早于入职日期 " + s.getHiredOn());
        }
        if (req.leftOn().isAfter(time.today())) {
            throw new BizException("离职日期不能晚于今天，请在离职当天或之后登记");
        }
        s.setLeftOn(req.leftOn());
        s.setLeaveReason(blankToNull(req.reason()));
        s.setUpdatedBy(currentUser.usernameOrSystem());
        s.setUpdatedAt(time.now());
        staff.save(s);
        audit.log("登记从业人员离职", s.getStaffNo(), s.getName() + "，" + s.getLeftOn() + " 离职", s.getLeaveReason());
        return views(List.of(s)).get(0);
    }

    /** 重新入职，或撤回录错的离职。原来的健康和培训记录接着用。 */
    @LocksFirst
    @Transactional
    public StaffView rejoin(Long id, RejoinReq req) {
        StaffMember s = lock(id);
        if (s.getLeftOn() == null) {
            throw new BizException(s.getName() + " 在职，不用重新入职");
        }
        if (req.postSince().isBefore(s.getHiredOn())) {
            throw new BizException("上岗日期不能早于入职日期 " + s.getHiredOn());
        }
        String was = s.getLeftOn().toString();
        s.setLeftOn(null);
        s.setLeaveReason(null);
        s.setPostSince(req.postSince());
        s.setUpdatedBy(currentUser.usernameOrSystem());
        s.setUpdatedAt(time.now());
        staff.save(s);
        audit.log("从业人员重新入职", s.getStaffNo(), s.getName() + "，原 " + was + " 离职，" + s.getPostSince() + " 重新上岗");
        return views(List.of(s)).get(0);
    }

    // ---------- 健康检查 ----------

    @LocksFirst
    @Transactional
    public HealthView registerHealth(Long staffId, HealthReq req) {
        StaffMember s = lock(staffId);
        LocalDate on = req.checkedOn();
        if (on.isAfter(time.today())) {
            throw new BizException("检查日期不能晚于今天");
        }
        if (on.getYear() < 2000) {
            throw new BizException("请核对检查日期");
        }
        LocalDate latest = StaffHealthRule.latestValidUntil(on);
        LocalDate until = req.validUntil() == null ? latest : req.validUntil();
        if (until.isBefore(on) || until.isAfter(latest)) {
            throw new BizException("有效期要在检查日期之后，最长 1 年（" + latest + "），上岗后每年要检查一次");
        }
        if (!req.fit() && blankToNull(req.handling()) == null) {
            throw new BizException("结论为不宜的，请写明岗位安排（如调离直接接触产品的岗位），不要写病名");
        }
        String key = staffId + "/" + on;
        if (checks.existsByDupKey(key)) {
            throw new BizException(s.getName() + " " + on + " 已登记过健康检查；录错的先作废再重新登记");
        }
        HealthCheck c = new HealthCheck();
        c.setStaffId(staffId);
        c.setCheckedOn(on);
        c.setValidUntil(until);
        c.setInstitution(req.institution().trim());
        c.setCertNo(blankToNull(req.certNo()));
        c.setFit(req.fit());
        c.setHandling(blankToNull(req.handling()));
        c.setCreatedBy(currentUser.usernameOrSystem());
        c.setCreatedAt(time.now());
        c.setDupKey(key);
        checks.save(c);
        // 结论不写进审计，要看到人员档案里看
        audit.log("登记健康检查", s.getStaffNo(), s.getName() + "，" + on + " 检查，有效期至 " + until);
        return view(c);
    }

    @LocksFirst
    @Transactional
    public HealthView voidHealth(Long staffId, Long checkId, VoidReq req) {
        StaffMember s = lock(staffId);
        HealthCheck c = checks.lockByIdAndStaffId(checkId, staffId).orElseThrow(() -> BizException.notFound("健康检查记录"));
        if (c.getVoidedAt() != null) {
            throw new BizException("这条健康检查记录已作废");
        }
        c.setDupKey(null);
        c.setVoidReason(req.reason().trim());
        c.setVoidedBy(currentUser.usernameOrSystem());
        c.setVoidedAt(time.now());
        checks.save(c);
        audit.log("作废健康检查", s.getStaffNo(), s.getName() + "，" + c.getCheckedOn() + " 检查", c.getVoidReason());
        return view(c);
    }

    // ---------- 工具 ----------

    private void apply(StaffMember s, StaffReq req) {
        if (req.postSince().isBefore(req.hiredOn())) {
            throw new BizException("上岗日期不能早于入职日期");
        }
        String username = blankToNull(req.username());
        if (username != null && !username.equals(s.getUsername())) {
            username = users.findByUsername(username).filter(u -> u.isEnabled() && !u.isPortal()).map(AppUser::getUsername)
                    .orElseThrow(() -> new BizException("请选择本企业在用的内部账号，不用系统的留空"));
            if (s.getId() == null ? staff.existsByUsername(username) : staff.existsByUsernameAndIdNot(username, s.getId())) {
                throw new BizException("账号 " + username + " 已关联另一位从业人员");
            }
        }
        if (req.departmentId() != null && !req.departmentId().equals(s.getDepartmentId())
                && departments.findById(req.departmentId()).filter(OrgDepartment::isActive).isEmpty()) {
            throw new BizException("请选择在用的部门，部门在“组织机构”里登记");
        }
        s.setStaffNo(req.staffNo().trim());
        s.setName(req.name().trim());
        s.setUsername(username);
        s.setDepartmentId(req.departmentId());
        s.setPostName(req.postName().trim());
        s.setDirectProduction(req.directProduction());
        s.setHiredOn(req.hiredOn());
        s.setPostSince(req.postSince());
    }

    private void save(StaffMember s) {
        try {
            staff.saveAndFlush(s);
        } catch (DataIntegrityViolationException e) {
            throw new BizException("工号 " + s.getStaffNo() + " 或关联账号刚刚被别人登记，请刷新后核对");
        }
    }

    private Map<String, Object> fields(StaffMember s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("工号", s.getStaffNo());
        m.put("姓名", s.getName());
        m.put("账号", s.getUsername());
        m.put("部门", s.getDepartmentId() == null ? null : departments.findById(s.getDepartmentId()).map(OrgDepartment::getName).orElse(null));
        m.put("岗位", s.getPostName());
        m.put("直接从事生产活动", s.isDirectProduction());
        m.put("入职日期", s.getHiredOn());
        m.put("上岗日期", s.getPostSince());
        return m;
    }

    private StaffMember lock(Long id) {
        return staff.lockById(id).orElseThrow(StaffService::staffNotFound);
    }

    private static BizException staffNotFound() {
        return BizException.notFound("从业人员");
    }

    private static void requireActive(StaffMember s) {
        if (s.getLeftOn() != null) {
            throw new BizException(s.getName() + " 已于 " + s.getLeftOn() + " 离职，要修改请先登记重新入职");
        }
    }

    private List<StaffView> views(List<StaffMember> list) {
        Map<Long, String> deptNames = departments.findAllById(list.stream().map(StaffMember::getDepartmentId).filter(java.util.Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(OrgDepartment::getId, OrgDepartment::getName));
        return StaffChecks.rows(checks, attendees, list, time.today()).stream().map(r -> {
            StaffMember s = r.staff();
            return new StaffView(s.getId(), s.getStaffNo(), s.getName(), s.getUsername(), s.getDepartmentId(),
                    s.getDepartmentId() == null ? null : deptNames.get(s.getDepartmentId()), s.getPostName(), s.isDirectProduction(), s.getHiredOn(),
                    s.getPostSince(), s.getLeftOn(), s.getLeaveReason(), r.health(), r.health().getLabel(), r.last() == null ? null : r.last().getCheckedOn(),
                    r.last() == null ? null : r.last().getValidUntil(), r.postPassedOn(), r.passedLate());
        }).toList();
    }

    private static HealthView view(HealthCheck c) {
        return new HealthView(c.getId(), c.getStaffId(), c.getCheckedOn(), c.getValidUntil(), c.getInstitution(), c.getCertNo(), c.isFit(), c.getHandling(),
                c.getCreatedBy(), c.getCreatedAt(), c.getVoidReason(), c.getVoidedBy(), c.getVoidedAt());
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
