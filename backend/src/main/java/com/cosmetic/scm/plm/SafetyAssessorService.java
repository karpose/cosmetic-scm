package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 化妆品安全评估人员资质档案管理。 */
@Service
@RequiredArgsConstructor
public class SafetyAssessorService {

    private final SafetyAssessorRepository repo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record SaveReq(
            @NotBlank(message = "请填写评估人员姓名") @Size(max = 80) String name,
            @NotBlank(message = "请填写专业背景与学历") @Size(max = 200) String qualification,
            @NotNull(message = "请填写从业年限") @Min(value = 5, message = "安全评估人员须具备 5 年以上相关专业从业经历") @Max(60) Integer experienceYears,
            @Size(max = 80) String certNo,
            LocalDate validUntil,
            @Size(max = 500) String note) {
    }

    public record View(
            Long id, String name, String qualification, int experienceYears, String certNo,
            LocalDate validUntil, boolean active, boolean expired, String note,
            String createdBy, LocalDateTime createdAt) {
    }

    @Transactional(readOnly = true)
    public List<View> list() {
        LocalDate today = time.today();
        return repo.findAllByOrderByActiveDescNameAsc().stream().map(a -> toView(a, today)).toList();
    }

    @Transactional
    public View create(SaveReq req) {
        SafetyAssessor a = new SafetyAssessor();
        apply(a, req);
        a.setActive(true);
        a.setCreatedBy(currentUser.usernameOrSystem());
        a.setCreatedAt(time.now());
        repo.save(a);
        audit.log("登记安全评估人员", a.getName(), a.getQualification() + "，" + a.getExperienceYears() + " 年经验");
        return toView(a, time.today());
    }

    @LocksFirst
    @Transactional
    public View update(Long id, SaveReq req) {
        SafetyAssessor a = repo.lockById(id).orElseThrow(() -> BizException.notFound("安全评估人员"));
        apply(a, req);
        repo.save(a);
        audit.log("更新安全评估人员", a.getName(), a.getQualification() + "，" + a.getExperienceYears() + " 年经验");
        return toView(a, time.today());
    }

    @LocksFirst
    @Transactional
    public View toggleActive(Long id, boolean active) {
        SafetyAssessor a = repo.lockById(id).orElseThrow(() -> BizException.notFound("安全评估人员"));
        a.setActive(active);
        repo.save(a);
        audit.log(active ? "启用安全评估人员" : "停用安全评估人员", a.getName(), active ? "启用" : "停用");
        return toView(a, time.today());
    }

    private static void apply(SafetyAssessor a, SaveReq req) {
        a.setName(req.name().trim());
        a.setQualification(req.qualification().trim());
        a.setExperienceYears(req.experienceYears());
        a.setCertNo(req.certNo() == null || req.certNo().isBlank() ? null : req.certNo().trim());
        a.setValidUntil(req.validUntil());
        a.setNote(req.note() == null || req.note().isBlank() ? null : req.note().trim());
    }

    private static View toView(SafetyAssessor a, LocalDate today) {
        boolean expired = a.getValidUntil() != null && a.getValidUntil().isBefore(today);
        return new View(a.getId(), a.getName(), a.getQualification(), a.getExperienceYears(),
                a.getCertNo(), a.getValidUntil(), a.isActive(), expired, a.getNote(),
                a.getCreatedBy(), a.getCreatedAt());
    }
}
