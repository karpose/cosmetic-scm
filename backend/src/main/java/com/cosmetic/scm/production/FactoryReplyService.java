package com.cosmetic.scm.production;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.DelayCause;
import com.cosmetic.scm.domain.FactoryReply;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.OemStage;
import com.cosmetic.scm.domain.rules.OemOrderRule;
import com.cosmetic.scm.oemportal.OemProgress;
import com.cosmetic.scm.oemportal.OemProgressRepository;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 受托厂对委托单的回复，品牌方这一侧：登记线下的接单和异议、答复异议。门户的回复在受托厂门户里写。 */
@Service
@RequiredArgsConstructor
public class FactoryReplyService {

    private final MfgOrderRepository orders;
    private final MoFactoryReplyRepository replies;
    private final OemProgressRepository progress;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final TimeProvider time;

    public record ReplyView(Long id, int revisionNo, FactoryReply reply, String replyLabel, String note, boolean offline, String factoryPerson,
                            String createdBy, LocalDateTime createdAt, String handledNote, String handledBy, LocalDateTime handledAt) {

        public static ReplyView of(MoFactoryReply r) {
            return new ReplyView(r.getId(), r.getRevisionNo(), r.getReply(), r.getReply().getLabel(), r.getNote(), r.isOffline(), r.getFactoryPerson(),
                    r.getCreatedBy(), r.getCreatedAt(), r.getHandledNote(), r.getHandledBy(), r.getHandledAt());
        }
    }

    /** 受托厂不用门户的：谁、用什么方式确认的。 */
    public record OfflineReq(@NotNull(message = "请选择接单或异议") FactoryReply reply,
                             @NotBlank(message = "请填写受托厂的确认人") @Size(max = 64) String factoryPerson,
                             @NotBlank(message = "请填写确认方式，例如回签的打印件、邮件；有异议的写清内容") @Size(max = 300) String note) {
    }

    /** 受托厂在电话、邮件里答复的交期。 */
    public record PromiseReq(@NotNull(message = "请选择承诺交期") LocalDate promiseDate, DelayCause delayCause,
                             @NotBlank(message = "请填写受托厂的答复人") @Size(max = 64) String factoryPerson,
                             @NotBlank(message = "请写明怎么答复的，延期的写清情况") @Size(max = 300) String note) {
    }

    public record AnswerReq(@NotBlank(message = "请填写怎么答复受托厂") @Size(max = 300) String note) {
    }

    @Transactional(readOnly = true)
    public List<ReplyView> history(Long moId) {
        return replies.findByMoIdInOrderById(List.of(moId)).stream().map(ReplyView::of).toList();
    }

    @Transactional
    @LocksFirst
    public List<ReplyView> registerOffline(Long moId, OfflineReq req) {
        MfgOrder mo = lock(moId);
        requireRepliable(mo, replies.findFirstByMoIdOrderByIdDesc(moId).orElse(null), req.reply());
        MoFactoryReply r = MoFactoryReply.of(mo, req.reply(), req.note().trim(), currentUser.usernameOrSystem(), time.now());
        r.setOffline(true);
        r.setFactoryPerson(req.factoryPerson().trim());
        replies.save(r);
        audit.log("登记受托厂线下回复", mo.getMoNo(), "第 " + mo.getRevisionNo() + " 版，" + req.reply().getLabel() + "，受托厂确认人 " + r.getFactoryPerson(), r.getNote());
        return history(moId);
    }

    /** 受托厂不用门户的，由品牌方登记它承诺的交期。 */
    @Transactional
    @LocksFirst
    public void registerPromise(Long moId, PromiseReq req) {
        MfgOrder mo = lock(moId);
        requireOpen(mo);
        if (req.promiseDate().equals(mo.getPromisedDate())) {
            throw new BizException("和现在承诺的交期相同，不用登记");
        }
        OemProgress p = new OemProgress();
        p.setMoId(moId);
        p.setStage(OemStage.NOTE);
        p.setNote(req.note().trim());
        p.setOffline(true);
        p.setFactoryPerson(req.factoryPerson().trim());
        p.setCreatedBy(currentUser.usernameOrSystem());
        p.setCreatedAt(time.now());
        String text = PromiseDates.apply(mo, p, req.promiseDate(), req.delayCause(), time.today());
        orders.save(mo);
        progress.save(p);
        audit.log("登记受托厂承诺交期", mo.getMoNo(), "受托厂答复人 " + p.getFactoryPerson() + text, p.getNote());
    }

    /** 不改委托单，只答复异议；受托厂看到答复后重新确认。要改数量、日期的走变更。 */
    @Transactional
    @LocksFirst
    public List<ReplyView> answer(Long moId, AnswerReq req) {
        MfgOrder mo = lock(moId);
        MoFactoryReply last = replies.findFirstByMoIdOrderByIdDesc(moId).orElse(null);
        if (MoFactoryReply.state(mo, last) != OemOrderRule.ReplyState.DISPUTED) {
            throw new BizException(mo.getMoNo() + " 没有待答复的异议");
        }
        last.setHandledNote(req.note().trim());
        last.setHandledBy(currentUser.usernameOrSystem());
        last.setHandledAt(time.now());
        replies.save(last);
        audit.log("答复受托厂异议", mo.getMoNo(), "异议：" + last.getNote(), last.getHandledNote());
        return history(moId);
    }

    /** 门户和线下登记共用：没完工的、受托厂看得到的单子才能回复，同一版不重复接单。 */
    public static void requireRepliable(MfgOrder mo, MoFactoryReply last, FactoryReply reply) {
        requireOpen(mo);
        OemOrderRule.ReplyState state = MoFactoryReply.state(mo, last);
        if (reply == FactoryReply.CONFIRMED && state == OemOrderRule.ReplyState.CONFIRMED) {
            throw new BizException(mo.getMoNo() + " 第 " + mo.getRevisionNo() + " 版已经确认过了");
        }
        if (reply == FactoryReply.DISPUTED && state == OemOrderRule.ReplyState.DISPUTED) {
            throw new BizException("上一次提出的异议还没有答复，请等答复后再提");
        }
    }

    private static void requireOpen(MfgOrder mo) {
        if (mo.getStatus() != MoStatus.PLANNED && mo.getStatus() != MoStatus.ISSUED) {
            throw new BizException(mo.getMoNo() + " " + mo.getStatus().getLabel() + "，不用再确认");
        }
        if (!mo.visibleToFactory()) {
            throw new BizException(mo.getMoNo() + " 还没有审批，受托厂还不能确认");
        }
    }

    private MfgOrder lock(Long moId) {
        MfgOrder mo = orders.lockById(moId).orElseThrow(() -> BizException.notFound("委托单"));
        if (mo.getMoType() != MoType.OEM) {
            throw new BizException(mo.getMoNo() + " 是自产工单，没有受托厂");
        }
        return mo;
    }
}
