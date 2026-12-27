package com.cosmetic.scm.qms;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 重大质量安全风险即时报告服务（主体责任规定第十一、十三条）。
 * 上报（QA/QSO）→ 法定代表人/授权代理人/管理员验密决策 → QSO 风险消除后关闭。
 */
@Service
@RequiredArgsConstructor
public class MajorRiskService {

    private final MajorRiskReportRepository reports;
    private final BatchRepository batches;
    private final LegalRepRepository legalReps;
    private final LegalRepProxyRepository proxies;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record CreateReq(@NotBlank(message = "请选择风险来源") @Size(max = 32) String riskSource,
                            @Size(max = 60) String sourceNo,
                            @Size(max = 40) String batchNo,
                            @NotBlank(message = "请填写风险标题") @Size(max = 200) String title,
                            @NotBlank(message = "请填写重大质量安全风险情况") @Size(max = 2000) String riskSummary,
                            @NotBlank(message = "请填写建议采取的控制措施") @Size(max = 1000) String suggestedAction,
                            boolean stopSuggested) {
    }

    public record DecideReq(@NotBlank(message = "请填写法定代表人决策意见") @Size(max = 1000) String opinion,
                            @NotNull(message = "请明确是否同意停止生产经营") Boolean stopApproved,
                            @NotBlank(message = "请输入签批密码") String password) {
    }

    public record CloseReq(@NotBlank(message = "请输入签批密码") String password) {
    }

    public record RiskView(Long id, String reportNo, String riskSource, String sourceNo, Long batchId, String batchNo,
                           String title, String riskSummary, String suggestedAction, boolean stopSuggested,
                           String status, String statusLabel, String reportedBy, LocalDateTime reportedAt,
                           String decisionBy, String decisionTitle, String decisionOpinion, Boolean stopApproved,
                           LocalDateTime decidedAt, String closedBy, LocalDateTime closedAt) {
    }

    @Transactional(readOnly = true)
    public List<RiskView> list() {
        List<MajorRiskReport> list = reports.findAllByOrderByIdDesc();
        Map<Long, Batch> bm = batches.findAllById(list.stream().map(MajorRiskReport::getBatchId)
                        .filter(java.util.Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
        return list.stream().map(r -> toView(r, bm)).toList();
    }

    @Transactional
    public RiskView create(CreateReq req) {
        Batch b = null;
        if (req.batchNo() != null && !req.batchNo().isBlank()) {
            b = batches.findByBatchNo(req.batchNo().trim())
                    .orElseThrow(() -> BizException.notFound("批号 " + req.batchNo().trim() + " "));
        }
        MajorRiskReport r = new MajorRiskReport();
        r.setReportNo(docNo.next("MR", time.today()));
        r.setRiskSource(req.riskSource().trim().toUpperCase());
        r.setSourceNo(req.sourceNo() == null || req.sourceNo().isBlank() ? null : req.sourceNo().trim());
        r.setBatchId(b == null ? null : b.getId());
        r.setTitle(req.title().trim());
        r.setRiskSummary(req.riskSummary().trim());
        r.setSuggestedAction(req.suggestedAction().trim());
        r.setStopSuggested(req.stopSuggested());
        r.setStatus("REPORTED");
        r.setReportedBy(currentUser.usernameOrSystem());
        r.setReportedAt(time.now());
        reports.save(r);
        audit.log("立即报告重大质量安全风险", r.getReportNo(), r.getTitle() + (r.isStopSuggested() ? "（建议停止生产经营）" : ""), r.getRiskSummary());
        return toView(r, b == null ? Map.of() : Map.of(b.getId(), b));
    }

    @LocksFirst
    @Transactional
    public RiskView decide(Long id, DecideReq req) {
        MajorRiskReport r = reports.lockById(id).orElseThrow(() -> BizException.notFound("重大风险报告"));
        if (!"REPORTED".equals(r.getStatus())) {
            throw new BizException("重大风险报告 " + r.getReportNo() + " 当前状态不能登记决策");
        }
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(r.getReportedBy())) {
            throw new BizException("决策签批人不能是报告提交人");
        }
        var receiver = QsoReportAccess.receiverOf(legalReps, proxies, signer.getUsername(), time.today());
        if (receiver.isEmpty() && !signer.hasRole(Role.ADMIN)) {
            throw new BizException("只有法定代表人、授权委托代理人或系统管理员能签批重大质量安全风险决策");
        }
        r.setStatus("DECIDED");
        r.setDecisionBy(signer.getDisplayName());
        r.setDecisionTitle(receiver.map(QsoReportAccess.Receiver::title).orElse("管理员"));
        r.setDecisionOpinion(req.opinion().trim());
        r.setStopApproved(req.stopApproved());
        r.setDecidedAt(time.now());
        reports.save(r);
        audit.log("签批重大质量安全风险决策", r.getReportNo(),
                r.getDecisionTitle() + " " + r.getDecisionBy() + (Boolean.TRUE.equals(r.getStopApproved()) ? "，同意停止生产经营" : "，暂不停产"),
                r.getDecisionOpinion());
        return single(r);
    }

    @LocksFirst
    @Transactional
    public RiskView close(Long id, CloseReq req) {
        MajorRiskReport r = reports.lockById(id).orElseThrow(() -> BizException.notFound("重大风险报告"));
        if (!"DECIDED".equals(r.getStatus())) {
            throw new BizException("重大风险报告 " + r.getReportNo() + " 需经法定代表人决策后才能关闭");
        }
        AppUser signer = signature.verifyQso(req.password(), null);
        r.setStatus("CLOSED");
        r.setClosedBy(signer.getDisplayName());
        r.setClosedAt(time.now());
        reports.save(r);
        audit.log("关闭重大质量安全风险报告", r.getReportNo(), "签批人 " + signer.getDisplayName());
        return single(r);
    }

    private RiskView single(MajorRiskReport r) {
        Map<Long, Batch> bm = r.getBatchId() == null ? Map.of()
                : batches.findById(r.getBatchId()).map(b -> Map.of(b.getId(), b)).orElse(Map.of());
        return toView(r, bm);
    }

    private static RiskView toView(MajorRiskReport r, Map<Long, Batch> bm) {
        Batch b = r.getBatchId() == null ? null : bm.get(r.getBatchId());
        String label = switch (r.getStatus()) {
            case "REPORTED" -> "待法定代表人决策";
            case "DECIDED" -> "已决策执行中";
            case "CLOSED" -> "已闭环关闭";
            default -> r.getStatus();
        };
        return new RiskView(r.getId(), r.getReportNo(), r.getRiskSource(), r.getSourceNo(), r.getBatchId(),
                b == null ? null : b.getBatchNo(), r.getTitle(), r.getRiskSummary(), r.getSuggestedAction(),
                r.isStopSuggested(), r.getStatus(), label, r.getReportedBy(), r.getReportedAt(),
                r.getDecisionBy(), r.getDecisionTitle(), r.getDecisionOpinion(), r.getStopApproved(),
                r.getDecidedAt(), r.getClosedBy(), r.getClosedAt());
    }
}
