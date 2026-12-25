package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import com.cosmetic.scm.domain.FactoryReply;

/** 委托单：什么时候要审批、数量能改到多少、受托厂有没有接单。 */
public final class OemOrderRule {

    /** 下单、变更或批准后几天没有接单就提醒。 */
    public static final int REPLY_DAYS = 2;

    private OemOrderRule() {
    }

    /** 受托厂对现在这一版的回复情况。 */
    public enum ReplyState {
        WAITING("待接单"),
        CONFIRMED("已接单"),
        /** 提了异议，品牌方还没有处理 */
        DISPUTED("有异议"),
        /** 异议已答复，等受托厂重新确认 */
        ANSWERED("异议已答复，待接单");

        private final String label;

        ReplyState(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    /** 新下的委托单：计划数量达到审批线的要审批，正好等于的也要。没设审批线的不审批。 */
    public static boolean needsApproval(BigDecimal plannedQty, BigDecimal approveQty) {
        return approveQty != null && plannedQty.compareTo(approveQty) >= 0;
    }

    /** 已经下单的加量，加完达到审批线的要审批；减量、只改日期的不用。 */
    public static boolean increaseNeedsApproval(BigDecimal before, BigDecimal after, BigDecimal approveQty) {
        return after.compareTo(before) > 0 && needsApproval(after, approveQty);
    }

    /** 已经完工入库的数量收不回去，计划数量不能改到比它少。 */
    public static Optional<String> qtyProblem(BigDecimal newQty, BigDecimal produced) {
        if (produced != null && newQty.compareTo(produced) < 0) {
            return Optional.of("已经完工 " + plain(produced) + "，计划数量不能少于它；不再生产的走“结束委托单”");
        }
        return Optional.empty();
    }

    /** last：最近一次回复，没有回复过的为空；不是现在这一版的回复不算。 */
    public static ReplyState reply(int revisionNo, FactoryReply last, Integer lastRevision, boolean handled) {
        if (last == null || lastRevision == null || lastRevision != revisionNo) {
            return ReplyState.WAITING;
        }
        if (last == FactoryReply.CONFIRMED) {
            return ReplyState.CONFIRMED;
        }
        return handled ? ReplyState.ANSWERED : ReplyState.DISPUTED;
    }

    /** 从受托厂看到这一版那天算起。 */
    public static boolean replyOverdue(LocalDate sentOn, LocalDate today) {
        return sentOn.plusDays(REPLY_DAYS).isBefore(today);
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
