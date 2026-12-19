package com.cosmetic.scm.domain.rules;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Optional;

public final class OemQsoRule {
    private OemQsoRule() {}

    public record Term(String name, LocalDate from, LocalDate to, boolean voided) {}

    public enum Status {
        NOT_DECLARED("完工申报未声明本厂质量安全负责人已审核批准生产和质量记录"),
        NO_QSO("审核当日没有登记在任的受托厂质量安全负责人"),
        MISMATCH("申报审核人与审核当日在任的受托厂质量安全负责人不一致"),
        OK("申报审核人与审核当日在任的受托厂质量安全负责人一致");

        private final String label;
        Status(String label) { this.label = label; }
        public String getLabel() { return label; }
    }

    public static Optional<String> on(Collection<Term> terms, LocalDate date) {
        return terms.stream().filter(t -> !t.voided() && !date.isBefore(t.from())
                && (t.to() == null || !date.isAfter(t.to()))).map(Term::name).findFirst();
    }

    public static Status check(Collection<Term> terms, boolean reviewed, String reviewer, LocalDate date) {
        if (!reviewed || reviewer == null || reviewer.isBlank() || date == null) return Status.NOT_DECLARED;
        return on(terms, date).map(name -> name.strip().equalsIgnoreCase(reviewer.strip())
                ? Status.OK : Status.MISMATCH).orElse(Status.NO_QSO);
    }
}
