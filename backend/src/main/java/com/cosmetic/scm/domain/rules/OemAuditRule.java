package com.cosmetic.scm.domain.rules;

import com.cosmetic.scm.domain.AuditResult;

/**
 * 受托厂审核（检查要点委托生产版第 6 项）：质量管理体系运行和实际生产能力分别评估，
 * 总的结论不能比两项里较差的那项好；可以更差（比如资质有问题）。
 */
public final class OemAuditRule {

    private OemAuditRule() {
    }

    /** 两项里较差的结论。 */
    public static AuditResult worse(AuditResult system, AuditResult capacity) {
        return system.compareTo(capacity) >= 0 ? system : capacity;
    }

    /** 总的结论是不是好过分项。 */
    public static boolean tooGood(AuditResult overall, AuditResult system, AuditResult capacity) {
        return overall.compareTo(worse(system, capacity)) < 0;
    }
}
