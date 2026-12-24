package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * 采购单按含税金额要谁审批。两条线都由使用者设置，没设的不按金额审批；正好等于审批线的也要审批。
 * 有行没填单价时金额不完整，设了审批线的一律要审批，补齐单价才能批。
 */
public final class PoApprovalRule {

    private PoApprovalRule() {
    }

    public enum Level {
        /** 不用审批 */
        NONE,
        /** 另一位有采购价格权限的人 */
        PEER,
        /** 财务或管理员 */
        SENIOR
    }

    public record Line(BigDecimal qty, BigDecimal unitPrice) {
    }

    /** 含税合计，没填单价的行不计。逐行四舍五入到分，和对账一致。 */
    public static BigDecimal total(List<Line> lines) {
        return lines.stream().filter(l -> l.unitPrice() != null)
                .map(l -> l.qty().multiply(l.unitPrice()).setScale(2, RoundingMode.HALF_UP))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** 数量为 0 的行（变更时取消的）不需要单价。 */
    public static boolean unpriced(List<Line> lines) {
        return lines.stream().anyMatch(l -> l.unitPrice() == null && l.qty().signum() > 0);
    }

    /** 只看金额。 */
    public static Level byAmount(List<Line> lines, BigDecimal approveFrom, BigDecimal seniorFrom) {
        BigDecimal total = total(lines);
        if (seniorFrom != null && total.compareTo(seniorFrom) >= 0) {
            return Level.SENIOR;
        }
        return approveFrom != null && total.compareTo(approveFrom) >= 0 ? Level.PEER : Level.NONE;
    }

    /** 新采购单要谁审批。 */
    public static Level forOrder(List<Line> lines, BigDecimal approveFrom, BigDecimal seniorFrom) {
        Level level = byAmount(lines, approveFrom, seniorFrom);
        return level == Level.NONE && approveFrom != null && unpriced(lines) ? Level.PEER : level;
    }

    /** 已经下单的改数量、加行：金额变大，而且改完达到审批线的要审批；减少的不用。 */
    public static boolean increaseNeedsApproval(List<Line> before, List<Line> after, BigDecimal approveFrom, BigDecimal seniorFrom) {
        return total(after).compareTo(total(before)) > 0 && byAmount(after, approveFrom, seniorFrom) != Level.NONE;
    }

    /** 改价使金额跨过了审批线（从不用审批到要审批，或到要财务、管理员审批）。没跨线的看改价免签额度。 */
    public static boolean crossesLine(List<Line> before, List<Line> after, BigDecimal approveFrom, BigDecimal seniorFrom) {
        return byAmount(after, approveFrom, seniorFrom).compareTo(byAmount(before, approveFrom, seniorFrom)) > 0;
    }
}
