package com.cosmetic.scm.domain.rules;

import java.time.LocalDate;

import com.cosmetic.scm.domain.Severity;

public final class AdverseReportRule {
    private AdverseReportRule() {}

    public static LocalDate deadline(LocalDate received, Severity severity) {
        return received.plusDays(severity == Severity.SERIOUS ? 7 : 30);
    }
}
