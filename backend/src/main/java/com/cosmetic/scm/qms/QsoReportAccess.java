package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.util.Optional;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.domain.AppointmentStatus;
import com.cosmetic.scm.domain.DelegationStatus;
import com.cosmetic.scm.security.Capability;

import org.springframework.http.HttpStatus;

/**
 * 质量管理体系运行报告、对质量安全负责人的考核评估谁能看（2026-12-22 用户确认：只给管理层和质量部）：管理员、质量检验、质量安全负责人，
 * 以及在任的法定代表人、生效中的被委托人本人（按关联的账号认，不看岗位）。页面、接口和附件共用，静态方法，不注入服务。
 */
public final class QsoReportAccess {

    public static final String PROXY_TITLE = "被委托人";

    /** 签收人的身份和姓名。 */
    public record Receiver(String title, String name) {
    }

    private QsoReportAccess() {
    }

    public static boolean allowed(LegalRepRepository reps, LegalRepProxyRepository proxies, String username, LocalDate today) {
        return Capability.VIEW_QSO_REPORT.granted() || receiverOf(reps, proxies, username, today).isPresent();
    }

    public static void require(LegalRepRepository reps, LegalRepProxyRepository proxies, String username, LocalDate today) {
        if (!allowed(reps, proxies, username, today)) {
            throw new BizException(HttpStatus.FORBIDDEN, "质量管理体系运行报告和考核评估只有管理员、质量部门和法定代表人（或被委托人）能看");
        }
    }

    /** 这个账号今天能以什么身份签收：在任法定代表人优先，其次生效中的被委托人。 */
    static Optional<Receiver> receiverOf(LegalRepRepository reps, LegalRepProxyRepository proxies, String username, LocalDate today) {
        Optional<Receiver> rep = reps.findFirstByStatus(AppointmentStatus.ACTIVE).filter(p -> username.equals(p.getUsername()))
                .map(p -> new Receiver(p.getTitle().getLabel(), p.getPersonName()));
        return rep.isPresent() ? rep : proxies.findByStatus(DelegationStatus.ACTIVE).stream()
                .filter(p -> username.equals(p.getUsername()) && covers(p, today)).findFirst().map(p -> new Receiver(PROXY_TITLE, p.getPersonName()));
    }

    static boolean covers(LegalRepProxy p, LocalDate day) {
        return !day.isBefore(p.getValidFrom()) && (p.getValidTo() == null || !day.isAfter(p.getValidTo()))
                && (p.getRevokedAt() == null || !day.isAfter(p.getRevokedAt().toLocalDate()));
    }
}
