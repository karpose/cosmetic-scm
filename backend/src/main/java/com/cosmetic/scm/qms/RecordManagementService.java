package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.DeviationArea;
import com.cosmetic.scm.domain.DeviationLevel;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.UserRepository;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class RecordManagementService {
    private final AccessReviewRepository reviews;
    private final BackupDrillRepository drills;
    private final AuditLogReviewRepository auditReviews;
    private final DeviationService deviations;
    private final UserRepository users;
    private final CurrentUser current;
    private final AuditService audit;
    private final TimeProvider time;
    private final RecordChecks checks;

    public record ReviewReq(@NotNull(message = "请选择复核日期") LocalDate recordDate,
            @NotBlank(message = "请填写复核范围") @Size(max = 500, message = "复核范围最多 500 字") String reviewScope,
            @NotNull(message = "请选择是否发现问题") Boolean issuesFound,
            @Size(max = 2000, message = "发现的问题最多 2000 字") String findings,
            @NotBlank(message = "请填写处理结果") @Size(max = 2000, message = "处理结果最多 2000 字") String resolution) {}

    public record DrillReq(@NotNull(message = "请选择演练日期") LocalDate recordDate,
            @NotBlank(message = "请填写备份文件名或时间点") @Size(max = 255, message = "备份标识最多 255 字") String backupRef,
            @NotBlank(message = "请填写恢复环境") @Size(max = 255, message = "恢复环境最多 255 字") String restoreEnv,
            @NotBlank(message = "请填写核对内容") @Size(max = 2000, message = "核对内容最多 2000 字") String checksDone,
            @NotNull(message = "请选择演练结果") Boolean successful,
            @PositiveOrZero(message = "用时不能为负数") Integer durationMinutes,
            @NotNull(message = "请选择执行人") Long performerId) {}

    public record AuditReviewReq(@NotNull(message = "请选择审阅日期") LocalDate reviewDate,
            @NotNull(message = "请选择审阅期间开始日期") LocalDate periodFrom,
            @NotNull(message = "请选择审阅期间结束日期") LocalDate periodTo,
            @NotNull(message = "请选择是否发现异常") Boolean abnormalFound,
            @Size(max = 2000) String findings,
            @NotBlank(message = "请填写审阅结论与处理结果") @Size(max = 2000) String resolution) {}

    public record VoidReq(@NotBlank(message = "请填写作废原因") @Size(max = 500, message = "作废原因最多 500 字") String reason) {}
    public record Account(Long id, String username, String displayName, List<String> roles) {}
    public record Ledger(List<AccessReview> reviews, List<BackupDrill> drills, List<AuditLogReview> auditReviews,
                         List<Account> accounts, RecordChecks.Result status) {}

    private List<Account> accounts() {
        return users.enabledInternalCandidates().stream().filter(u -> !u.isPortal())
                .sorted(Comparator.comparing(AppUser::getUsername))
                .map(u -> new Account(u.getId(), u.getUsername(), u.getDisplayName(),
                        u.getRoles().stream().map(Enum::name).sorted().toList())).toList();
    }

    @Transactional(readOnly = true)
    public Ledger ledger(Integer year) {
        LocalDate today = time.today();
        List<AuditLogReview> allAuditReviews = auditReviews.findAllByOrderByReviewDateDescIdDesc();
        if (year == null) {
            return new Ledger(reviews.findAllByOrderByRecordDateDescIdDesc(),
                    drills.findAllByOrderByRecordDateDescIdDesc(), allAuditReviews, accounts(), checks.asOf(today));
        }
        if (year < 1000 || year > today.getYear()) throw new BizException("请选择有效的历史年份");
        LocalDate from = LocalDate.of(year, 1, 1);
        LocalDate to = LocalDate.of(year, 12, 31);
        return new Ledger(reviews(from, to), drills(from, to),
                allAuditReviews.stream().filter(x -> !x.getReviewDate().isBefore(from) && !x.getReviewDate().isAfter(to)).toList(),
                accounts(), checks.asOf(today));
    }

    List<AccessReview> reviews(LocalDate from, LocalDate to) {
        return reviews.findByRecordDateBetweenOrderByRecordDateDescIdDesc(
                from == null ? LocalDate.of(1000, 1, 1) : from, to == null ? time.today() : to);
    }

    List<BackupDrill> drills(LocalDate from, LocalDate to) {
        return drills.findByRecordDateBetweenOrderByRecordDateDescIdDesc(
                from == null ? LocalDate.of(1000, 1, 1) : from, to == null ? time.today() : to);
    }

    private String reviewer() {
        AppUser user = current.get();
        if (!user.hasRole(Role.ADMIN) && !user.hasRole(Role.QSO)) {
            throw new BizException(org.springframework.http.HttpStatus.FORBIDDEN, "仅管理员和质量安全负责人可登记或作废记录");
        }
        return user.getUsername();
    }

    private void register(ManagementRecord r, LocalDate date) {
        if (date.isAfter(time.today()) || date.getYear() < 1000) throw new BizException("请选择有效日期，不能晚于今天");
        r.setRecordDate(date);
        r.setReviewer(reviewer());
        r.setCreatedAt(time.now());
    }

    @Transactional
    public AccessReview review(ReviewReq req) {
        if (req.issuesFound() && (req.findings() == null || req.findings().isBlank())) {
            throw new BizException("请写明发现的问题");
        }
        AccessReview r = new AccessReview();
        register(r, req.recordDate());
        var snapshot = accounts();
        r.setAccountCount(snapshot.size());
        r.setAccountSnapshot(snapshot.stream().map(a -> a.username() + "：" + String.join(", ", a.roles()))
                .collect(Collectors.joining("\n")));
        r.setReviewScope(req.reviewScope());
        r.setIssuesFound(req.issuesFound());
        r.setFindings(req.findings());
        r.setResolution(req.resolution());
        reviews.save(r);
        audit.log("登记账号权限复核", "access_review#" + r.getId(), r.getRecordDate() + "，在用内部账号 " + r.getAccountCount()
                + (r.isIssuesFound() ? " 个，发现问题" : " 个，未发现问题"));
        return r;
    }

    @Transactional
    public BackupDrill drill(DrillReq req) {
        BackupDrill r = new BackupDrill();
        register(r, req.recordDate());
        AppUser performer = users.findById(req.performerId())
                .filter(u -> u.isEnabled() && !u.isPortal() && u.getPartnerId() == null)
                .orElseThrow(() -> new BizException("请选择在用内部账号作为执行人"));
        if (performer.getUsername().equals(r.getReviewer())) throw new BizException("执行人不能复核本人演练，请换另一位复核人登记");
        r.setPerformedBy(performer.getUsername());
        r.setBackupRef(req.backupRef());
        r.setRestoreEnv(req.restoreEnv());
        r.setChecksDone(req.checksDone());
        r.setSuccessful(req.successful());
        r.setDurationMinutes(req.durationMinutes());
        drills.save(r);
        String devNote = "";
        if (!r.isSuccessful()) {
            var dev = deviations.create(new DeviationService.DeviationReq(r.getRecordDate(), DeviationArea.OTHER,
                    DeviationLevel.MAJOR, null, "电子记录备份恢复演练失败（" + r.getBackupRef() + "）",
                    "恢复环境：" + r.getRestoreEnv() + "；核对内容：" + r.getChecksDone(),
                    "已记录演练失败并启动原因排查", time.today().plusDays(15)));
            devNote = "，已自动生成重大偏差 " + dev.deviationNo();
        }
        audit.log("登记备份恢复演练", "backup_drill#" + r.getId(), r.getRecordDate() + (r.isSuccessful() ? " 成功" : " 失败") + devNote);
        return r;
    }

    @Transactional
    public AuditLogReview createAuditReview(AuditReviewReq req) {
        if (req.reviewDate().isAfter(time.today())) {
            throw new BizException("审阅日期不能晚于今天");
        }
        if (req.periodFrom().isAfter(req.periodTo())) {
            throw new BizException("审阅开始日期不能晚于结束日期");
        }
        if (req.abnormalFound() && (req.findings() == null || req.findings().isBlank())) {
            throw new BizException("发现异常时请写明异常情况");
        }
        AuditLogReview r = new AuditLogReview();
        r.setReviewDate(req.reviewDate());
        r.setPeriodFrom(req.periodFrom());
        r.setPeriodTo(req.periodTo());
        r.setAbnormalFound(req.abnormalFound());
        r.setFindings(req.findings() == null || req.findings().isBlank() ? null : req.findings().trim());
        r.setResolution(req.resolution().trim());
        r.setReviewer(reviewer());
        r.setCreatedAt(time.now());
        auditReviews.save(r);
        audit.log("登记审计日志定期审阅", "audit_review#" + r.getId(),
                r.getPeriodFrom() + " 至 " + r.getPeriodTo() + (r.isAbnormalFound() ? "，发现异常" : "，无异常"), r.getResolution());
        return r;
    }

    @LocksFirst
    @Transactional
    public void voidReview(Long id, VoidReq req) {
        var r = reviews.lockById(id).orElseThrow(() -> BizException.notFound("账号权限复核记录"));
        invalidate(r, req, "作废账号权限复核", "access_review#");
    }

    @LocksFirst
    @Transactional
    public void voidDrill(Long id, VoidReq req) {
        var r = drills.lockById(id).orElseThrow(() -> BizException.notFound("备份恢复演练记录"));
        invalidate(r, req, "作废备份恢复演练", "backup_drill#");
    }

    private void invalidate(ManagementRecord r, VoidReq req, String action, String prefix) {
        if (r.getVoidedAt() != null) throw new BizException("记录已作废，请刷新列表");
        r.setVoidReason(req.reason().trim());
        r.setVoidedBy(reviewer());
        r.setVoidedAt(time.now());
        audit.log(action, prefix + r.getId(), r.getRecordDate().toString(), r.getVoidReason());
    }
}
