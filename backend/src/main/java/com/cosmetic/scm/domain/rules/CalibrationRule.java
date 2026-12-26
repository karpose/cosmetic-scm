package com.cosmetic.scm.domain.rules;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** 设备校准：到期日怎么算，不合格时要评估哪一段时间的使用。 */
public final class CalibrationRule {

    private CalibrationRule() {
    }

    /** 一次校准，按登记顺序的 id。 */
    public record Record(long id, LocalDate date, boolean pass) {
    }

    /** 评估范围：从 from 起（含），到 to 为止（含）。为空表示这一头没有限制。 */
    public record Range(LocalDate from, LocalDate to) {

        public boolean covers(LocalDate usedOn) {
            return (from == null || !usedOn.isBefore(from)) && (to == null || !usedOn.isAfter(to));
        }
    }

    /** 下次到期最晚是校准日期加周期；手填的只能更早（证书上写得更短的）。 */
    public static LocalDate dueLimit(LocalDate calibrated, int cycleMonths) {
        return calibrated.plusMonths(cycleMonths);
    }

    public static Optional<String> dueProblem(LocalDate calibrated, int cycleMonths, LocalDate entered) {
        if (entered == null) {
            return Optional.empty();
        }
        if (!entered.isAfter(calibrated)) {
            return Optional.of("下次校准日期要晚于本次校准日期");
        }
        LocalDate limit = dueLimit(calibrated, cycleMonths);
        return entered.isAfter(limit) ? Optional.of("下次校准日期最晚是 " + limit + "（校准日期加周期 " + cycleMonths + " 个月）；周期要改的请先核对设备台账") : Optional.empty();
    }

    /** 最近一次校准：按校准日期，同一天的按登记先后。 */
    public static Optional<Record> latest(List<Record> all) {
        return all.stream().max(CalibrationRule::compare);
    }

    /** 这次不合格要评估的使用范围：从前一次合格到后一次合格（补登旧记录时才有后一次）。 */
    public static Range affected(List<Record> all, Record failed) {
        LocalDate from = all.stream().filter(r -> r.pass() && compare(r, failed) < 0).max(CalibrationRule::compare).map(Record::date).orElse(null);
        LocalDate to = all.stream().filter(r -> r.pass() && compare(r, failed) > 0).min(CalibrationRule::compare).map(Record::date).orElse(null);
        return new Range(from, to);
    }

    private static int compare(Record a, Record b) {
        int byDate = a.date().compareTo(b.date());
        return byDate != 0 ? byDate : Long.compare(a.id(), b.id());
    }
}
