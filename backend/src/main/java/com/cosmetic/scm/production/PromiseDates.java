package com.cosmetic.scm.production;

import java.time.LocalDate;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.domain.DelayCause;
import com.cosmetic.scm.domain.rules.DeliveryRule;
import com.cosmetic.scm.oemportal.OemProgress;

/** 受托厂承诺交期的规则，门户回传、接单和品牌方线下登记共用。调用前要先锁委托单。 */
public final class PromiseDates {

    private PromiseDates() {
    }

    /**
     * 把承诺的交期写到委托单和这条进度记录上。留空或者没变的不处理。
     *
     * @return 写进审计的文字，没有新交期时为空字符串
     */
    public static String apply(MfgOrder mo, OemProgress p, LocalDate next, DelayCause cause, LocalDate today) {
        LocalDate current = mo.getPromisedDate();
        if (next == null || next.equals(current)) {
            return "";
        }
        if (next.isBefore(today)) {
            throw new BizException("承诺交期不能早于今天");
        }
        if (DeliveryRule.needsDelayReason(mo.getPlannedDate(), current, next)) {
            if (cause == null || p.getNote() == null || p.getNote().isBlank()) {
                throw new BizException("承诺交期 " + next + (current == null ? " 晚于计划日期 " + mo.getPlannedDate() : " 比上次承诺的 " + current + " 晚")
                        + "，请选择延期原因，并在说明里写清情况");
            }
            p.setDelayCause(cause);
        }
        p.setPromiseDate(next);
        if (mo.getFirstPromisedDate() == null) {
            mo.setFirstPromisedDate(next);
        }
        mo.setPromisedDate(next);
        return (current == null ? "，承诺交期 " + next : "，承诺交期 " + current + " 改为 " + next)
                + (p.getDelayCause() == null ? "" : "，延期原因：" + p.getDelayCause().getLabel());
    }
}
