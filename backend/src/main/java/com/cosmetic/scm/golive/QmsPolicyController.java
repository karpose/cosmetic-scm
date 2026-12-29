package com.cosmetic.scm.golive;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * QMS 质量与合规在线管控策略（V109，对标 PlmPolicyController）。
 * QA / QSO 提出变更申请，另一位 QSO 验密签批生效，全程审计留痕，无需改环境变量重启服务。
 */
@RestController
@RequestMapping("/api/golive/qms")
@RequiredArgsConstructor
public class QmsPolicyController {

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser user;
    private final SignatureService signature;

    public record Policy(String code, String label, String requestId, boolean enforced, Boolean proposed, String reason,
                         String by, LocalDateTime proposedAt, String reviewer, LocalDateTime reviewedAt, String outcome) {
    }

    public record Proposal(@NotNull Boolean enabled, @NotBlank(message = "请填写变更原因") @Size(max = 500) String reason) {
    }

    public record Review(@NotBlank String requestId, @NotNull Boolean approve, @NotBlank(message = "请输入签批密码") String password) {
    }

    private static String labelOf(String code) {
        return switch (code) {
            case "OEM_REQUIRE_QSO_REVIEW" -> "委托生产放行强制核对受托方 QSO 审核";
            case "OEM_REQUIRE_REPORT_FILE" -> "委托生产放行强制选择出厂检验报告文件";
            case "LABEL_REQUIRE_CHECK" -> "上市放行强制核对标签生产企业一致性";
            case "OEM_REQUIRE_CONTRACT" -> "下委托单强制要求有效委托生产合同";
            case "OEM_REQUIRE_SPEC_ACK" -> "委托单首次发料强制要求受托方确认供料验收标准";
            case "COMPLIANCE_REQUIRE_DOCS" -> "上市放行强制要求齐全合规资料";
            case "COMPLIANCE_REQUIRE_CONSISTENCY" -> "首次发料强制要求生产一致性审核通过";
            case "QSO_ENFORCE_AUTHORITY" -> "QSO 签批强校验任职档案与授权职责范围";
            default -> code;
        };
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','QA','QSO')")
    public List<Policy> list() {
        return jdbc.query("select * from qms_policy order by policy_code", (r, i) -> {
            String code = r.getString("policy_code");
            return new Policy(code, labelOf(code), r.getString("request_id"), r.getBoolean("enforced"),
                    r.getObject("proposed") == null ? null : r.getBoolean("proposed"),
                    r.getString("reason"), r.getString("proposed_by"),
                    r.getObject("proposed_at", LocalDateTime.class),
                    r.getString("reviewed_by"), r.getObject("reviewed_at", LocalDateTime.class),
                    r.getString("outcome"));
        });
    }

    @PostMapping("/{code}")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    @Transactional
    public void propose(@PathVariable String code, @Valid @RequestBody Proposal req) {
        list().stream().filter(p -> p.code().equals(code)).findFirst()
                .orElseThrow(() -> BizException.notFound("QMS 策略参数"));
        int n = jdbc.update(
                "update qms_policy set request_id=?,proposed=?,reason=?,proposed_by=?,proposed_at=?,reviewed_by=null,reviewed_at=null,outcome=null where policy_code=? and proposed is null and enforced<>?",
                UUID.randomUUID().toString(), req.enabled(), req.reason().trim(), user.usernameOrSystem(), time.now(), code, req.enabled());
        if (n != 1) {
            throw new BizException("已有待签批申请或无需变更，请刷新");
        }
        audit.log("申请 QMS 管控策略变更", code, labelOf(code) + " → " + (req.enabled() ? "强制开启" : "关闭"), req.reason().trim());
    }

    @PostMapping("/{code}/review")
    @PreAuthorize("hasRole('QSO')")
    @Transactional
    public void review(@PathVariable String code, @Valid @RequestBody Review req) {
        var pending = jdbc.query(
                "select proposed_by, proposed from qms_policy where policy_code=? and request_id=? and proposed is not null for update",
                (r, i) -> new String[] { r.getString(1), String.valueOf(r.getBoolean(2)) }, code, req.requestId());
        if (pending.isEmpty()) {
            throw new BizException("没有待签批的 QMS 策略申请");
        }
        String me = signature.verifyQso(req.password(), null).getUsername();
        if (me.equals(pending.get(0)[0])) {
            throw new BizException("不能签批自己提交的策略申请");
        }
        jdbc.update(
                "update qms_policy set enforced=case when ? then proposed else enforced end,proposed=null,reviewed_by=?,reviewed_at=?,outcome=? where policy_code=?",
                req.approve(), me, time.now(), req.approve() ? "APPROVED" : "REJECTED", code);
        audit.log(req.approve() ? "签批 QMS 管控策略变更" : "退回 QMS 管控策略变更", code,
                labelOf(code) + "，申请值=" + pending.get(0)[1]);
    }
}
