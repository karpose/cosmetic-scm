package com.cosmetic.scm.golive;

import java.util.List;
import java.time.LocalDateTime;
import com.cosmetic.scm.common.*;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/golive/plm")
@RequiredArgsConstructor
public class PlmPolicyController {
    private final JdbcTemplate jdbc;
    private final ControlSettings settings;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser user;
    private final SignatureService signature;

    public record Policy(String code, String requestId, boolean baseline, boolean enforced, Boolean proposed, String reason, String by,
                         LocalDateTime proposedAt, String reviewer, LocalDateTime reviewedAt, String outcome) {}
    public record Proposal(@NotNull Boolean enabled, @NotBlank @Size(max=500) String reason) {}
    public record Review(@NotBlank String requestId, @NotNull Boolean approve, @NotBlank String password) {}

    private boolean baseline(String key) {
        return switch (key) {
            case "CHANGE_FOR_PROCESS", "FILING_REQUIRE_FACTS" -> false;
            default -> "true".equals(settings.value(ControlParam.valueOf(key)));
        };
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','QA','QSO')")
    public List<Policy> list() {
        return jdbc.query("select * from plm_policy order by policy_code", (r,i) ->
                new Policy(r.getString("policy_code"),r.getString("request_id"),baseline(r.getString("policy_code")),r.getBoolean("enforced"),
                        r.getObject("proposed")==null ? null : r.getBoolean("proposed"),r.getString("reason"),r.getString("proposed_by"),
                        r.getObject("proposed_at",LocalDateTime.class),r.getString("reviewed_by"),r.getObject("reviewed_at",LocalDateTime.class),r.getString("outcome")));
    }

    @PostMapping("/{code}")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    @Transactional
    public void propose(@PathVariable String code,@Valid @RequestBody Proposal req) {
        var row = list().stream().filter(p -> p.code().equals(code)).findFirst().orElseThrow(() -> BizException.notFound("参数"));
        if (row.baseline()) throw new BizException("部署配置已强制，不能在此变更");
        int n = jdbc.update("update plm_policy set request_id=?,proposed=?,reason=?,proposed_by=?,proposed_at=?,reviewed_by=null,reviewed_at=null,outcome=null where policy_code=? and proposed is null and enforced<>?",
                java.util.UUID.randomUUID().toString(),req.enabled(),req.reason().trim(),user.usernameOrSystem(),time.now(),code,req.enabled());
        if (n!=1) throw new BizException("已有申请或无需变更，请刷新");
        audit.log("申请研发管控变更",code,"强制执行="+req.enabled(),req.reason());
    }

    @PostMapping("/{code}/review")
    @PreAuthorize("hasRole('QSO')")
    @Transactional
    public void review(@PathVariable String code,@Valid @RequestBody Review req) {
        var pending = jdbc.query("select * from plm_policy where policy_code=? and request_id=? and proposed is not null for update",
                (r,i)->new String[]{r.getString("proposed_by"),String.valueOf(r.getBoolean("proposed"))},code,req.requestId());
        if (pending.isEmpty()) throw new BizException("没有待签批申请");
        String me = signature.verify(req.password()).getUsername();
        if (me.equals(pending.get(0)[0])) throw new BizException("不能签批自己的申请");
        if (req.approve() && baseline(code)) throw new BizException("部署配置已强制，请退回");
        jdbc.update("update plm_policy set enforced=case when ? then proposed else enforced end,proposed=null,reviewed_by=?,reviewed_at=?,outcome=? where policy_code=?",
                req.approve(),me,time.now(),req.approve()?"APPROVED":"REJECTED",code);
        audit.log(req.approve()?"签批研发管控变更":"退回研发管控变更",code,"申请值="+pending.get(0)[1]);
    }
}
