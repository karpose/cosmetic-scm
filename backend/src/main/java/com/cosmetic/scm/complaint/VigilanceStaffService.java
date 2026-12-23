package com.cosmetic.scm.complaint;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.VigilanceDuty;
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
 * 指定投诉处理人（GMP 第六十一条，检查要点第 22 项第 2 点）和不良反应监测人员（第六十二条，第 23 项第 2 点）。
 * 要用在用的内部账号，写明具备的知识和培训情况。人数够不够由质量部门判断，系统只核对有没有。
 */
@Service
@RequiredArgsConstructor
public class VigilanceStaffService {

    private final VigilanceStaffRepository staff;
    private final UserRepository users;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record StaffReq(@NotNull(message = "请选择职责") VigilanceDuty duty, @NotBlank(message = "请选择人员") @Size(max = 64) String username,
                           @NotBlank(message = "请写明具备的专业知识和培训情况") @Size(max = 500, message = "知识和培训情况最多 500 字") String qualification,
                           @NotNull(message = "请选择开始日期") LocalDate startedOn) {
    }

    public record EndReq(@NotNull(message = "请选择卸任日期") LocalDate endedOn,
                         @NotBlank(message = "请填写卸任原因") @Size(max = 300, message = "卸任原因最多 300 字") String reason) {
    }

    /** usable：账号还在用。 */
    public record StaffView(Long id, VigilanceDuty duty, String dutyLabel, String username, String personName, String qualification, LocalDate startedOn,
                            boolean usable, LocalDate endedOn, String endReason, String createdBy, LocalDateTime createdAt) {
    }

    /** 可以指定的内部账号，只有账号和姓名。 */
    public record Candidate(String username, String name) {
    }

    public record Ledger(List<StaffView> staff, List<Candidate> candidates) {
    }

    @Transactional(readOnly = true)
    public Ledger ledger() {
        List<AppUser> internal = users.enabledInternalCandidates().stream().filter(u -> !u.isPortal()).toList();
        Set<String> usable = internal.stream().map(AppUser::getUsername).collect(Collectors.toSet());
        return new Ledger(staff.findAllByOrderByEndedOnAscIdDesc().stream().map(s -> view(s, usable.contains(s.getUsername()))).toList(),
                internal.stream().map(u -> new Candidate(u.getUsername(), nameOf(u))).toList());
    }

    @Transactional
    public StaffView assign(StaffReq req) {
        AppUser u = users.findByUsername(req.username()).filter(x -> x.isEnabled() && !x.isPortal())
                .orElseThrow(() -> new BizException("账号 " + req.username() + " 不是本企业在用的内部账号"));
        if (req.startedOn().isAfter(time.today())) {
            throw new BizException("开始日期不能晚于今天");
        }
        if (staff.existsByDutyAndUsernameAndEndedOnIsNull(req.duty(), u.getUsername())) {
            throw new BizException(nameOf(u) + " 已经是" + req.duty().getLabel() + "人员");
        }
        VigilanceStaff s = new VigilanceStaff();
        s.setDuty(req.duty());
        s.setUsername(u.getUsername());
        s.setPersonName(nameOf(u));
        s.setQualification(req.qualification().trim());
        s.setStartedOn(req.startedOn());
        s.setCreatedBy(currentUser.usernameOrSystem());
        s.setCreatedAt(time.now());
        s.setOpenKey(req.duty() + "/" + u.getUsername());
        try {
            staff.saveAndFlush(s);
        } catch (DataIntegrityViolationException e) {
            throw new BizException(nameOf(u) + " 已经是" + req.duty().getLabel() + "人员");
        }
        audit.log("指定" + req.duty().getLabel() + "人员", u.getUsername(), nameOf(u) + "，" + s.getStartedOn() + " 起", s.getQualification());
        return view(s, true);
    }

    /** 卸任后，分给他、还没调查的投诉回到“待指定处理人”。 */
    @LocksFirst
    @Transactional
    public StaffView end(Long id, EndReq req) {
        VigilanceStaff s = staff.lockById(id).orElseThrow(() -> BizException.notFound("指定人员"));
        if (s.getEndedOn() != null) {
            throw new BizException(s.getPersonName() + " 已经卸任");
        }
        if (req.endedOn().isAfter(time.today()) || req.endedOn().isBefore(s.getStartedOn())) {
            throw new BizException("卸任日期应在 " + s.getStartedOn() + " 到今天之间");
        }
        s.setEndedOn(req.endedOn());
        s.setEndReason(req.reason().trim());
        s.setEndedBy(currentUser.usernameOrSystem());
        s.setEndedAt(time.now());
        s.setOpenKey(null);
        staff.save(s);
        audit.log(s.getDuty().getLabel() + "人员卸任", s.getUsername(), s.getPersonName() + "，" + s.getEndedOn() + " 卸任", s.getEndReason());
        return view(s, users.findByUsername(s.getUsername()).map(AppUser::isEnabled).orElse(false));
    }

    private static String nameOf(AppUser u) {
        return u.getDisplayName() == null || u.getDisplayName().isBlank() ? u.getUsername() : u.getDisplayName();
    }

    private static StaffView view(VigilanceStaff s, boolean usable) {
        return new StaffView(s.getId(), s.getDuty(), s.getDuty().getLabel(), s.getUsername(), s.getPersonName(), s.getQualification(), s.getStartedOn(), usable,
                s.getEndedOn(), s.getEndReason(), s.getCreatedBy(), s.getCreatedAt());
    }
}
