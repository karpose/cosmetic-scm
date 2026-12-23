package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.util.Optional;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.qms.QsoReportAccess.Receiver;

/**
 * 报告法定代表人的签收人：体系运行报告、部门责任制评估、年度自查报告共用。静态方法，只读仓库。
 * 有账号的在系统里签收（按账号认人），没有账号的按签字的纸质报告登记（按签收那天在任的取）。
 */
final class LegalRepReceipts {

    private LegalRepReceipts() {
    }

    /** 当前签批账号今天能以什么身份签收；reporter 是报告人，不能签收自己的报告。 */
    static Receiver online(LegalRepRepository reps, LegalRepProxyRepository proxies, String username, LocalDate today, String reporter) {
        Receiver who = QsoReportAccess.receiverOf(reps, proxies, username, today)
                .orElseThrow(() -> new BizException("只有在任的法定代表人或生效中的被委托人能签收；他们没有关联系统账号的，请打印签字后上传扫描件，再登记签收"));
        if (username.equals(reporter)) {
            throw new BizException("签收人不能是报告人");
        }
        return who;
    }

    /** 纸质签收：day 不早于报告日期、不晚于今天，那天要有在任的人。 */
    static Receiver paper(LegalRepRepository reps, LegalRepProxyRepository proxies, LocalDate day, boolean byProxy, LocalDate reportOn, LocalDate today) {
        if (day.isAfter(today)) {
            throw new BizException("签收日期不能晚于今天");
        }
        if (day.isBefore(reportOn)) {
            throw new BizException("签收日期不能早于报告日期 " + reportOn);
        }
        return (byProxy ? proxyOn(proxies, day).map(p -> new Receiver(QsoReportAccess.PROXY_TITLE, p.getPersonName()))
                : repOn(reps, day).map(p -> new Receiver(p.getTitle().getLabel(), p.getPersonName())))
                .orElseThrow(() -> new BizException(day + " 没有在任的" + (byProxy ? "被委托人" : "法定代表人") + "，请先在“组织机构”里登记，或核对签收日期"));
    }

    /** 那天在任的法定代表人；换人当天前后任都算，取新任。 */
    private static Optional<LegalRep> repOn(LegalRepRepository reps, LocalDate day) {
        return reps.findAllByOrderByIdDesc().stream()
                .filter(p -> !day.isBefore(p.getAppointedOn()) && (p.getEndedOn() == null || !day.isAfter(p.getEndedOn()))).findFirst();
    }

    private static Optional<LegalRepProxy> proxyOn(LegalRepProxyRepository proxies, LocalDate day) {
        return proxies.findAllByOrderByIdDesc().stream().filter(p -> QsoReportAccess.covers(p, day)).findFirst();
    }
}
