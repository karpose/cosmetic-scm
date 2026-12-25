package com.cosmetic.scm.production;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.production.ProductionService.MoView;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 委托单审批：待审批的不能发料、不能打印，受托厂也看不到。审批人不能是下单人，也不能是审批前改过这张单的人。 */
@Service
@RequiredArgsConstructor
public class OrderApprovalService {

    private final MfgOrderRepository orders;
    private final ProductionService production;
    private final MasterLookup lookup;
    private final SignatureService signature;
    private final AuditService audit;
    private final TimeProvider time;

    /** 委托单和变更的审批共用。 */
    public record DecideReq(@NotNull(message = "请选择同意或退回") Boolean approve,
                            @Size(max = 300) String note,
                            @NotBlank(message = "请输入签批密码") String password) {

        String trimmedNote() {
            return note == null || note.isBlank() ? null : note.trim();
        }
    }

    @Transactional(readOnly = true)
    public List<MoView> pending() {
        return production.views(orders.findByApprovalStatusAndStatusOrderById(PoApproval.PENDING, MoStatus.PLANNED).stream().filter(m -> !m.rework()).toList());
    }

    /** 退回的委托单作废，改好后重新下单。下单人自己不想要了用“取消”。 */
    @Transactional
    @LocksFirst
    public MoView decide(Long moId, DecideReq req) {
        MfgOrder mo = orders.lockById(moId).orElseThrow(() -> BizException.notFound("委托单"));
        if (mo.getApprovalStatus() != PoApproval.PENDING || mo.getStatus() != MoStatus.PLANNED) {
            throw new BizException(mo.getMoNo() + " " + (mo.getStatus() == MoStatus.CANCELLED ? mo.getStatus().getLabel() : mo.getApprovalStatus().getLabel()) + "，请刷新后再看");
        }
        if (mo.rework()) {
            throw new BizException(mo.getMoNo() + " 是返工单，由质量部门批准");
        }
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(mo.getCreatedBy()) || signer.getUsername().equals(mo.getEditedBy())) {
            throw new BizException("审批人不能是下单人或改过这张单的人，请由另一位生产或管理员账号审批");
        }
        String note = req.trimmedNote();
        if (req.approve()) {
            // 等审批期间受托厂、备案、召回的状态可能变了
            production.requireOrderable(lookup.partner(mo.getFactoryId()), lookup.item(mo.getFgItemId()), mo.getStage(), "批准委托单");
            mo.setApprovalStatus(PoApproval.APPROVED);
        } else {
            if (note == null) {
                throw new BizException("退回时请写明原因");
            }
            String reason = "审批退回：" + note;
            mo.setApprovalStatus(PoApproval.REJECTED);
            mo.setStatus(MoStatus.CANCELLED);
            mo.setCancelReason(reason.length() > 200 ? reason.substring(0, 200) : reason);
            mo.setCancelledBy(signer.getUsername());
            mo.setCancelledAt(time.now());
            production.closeFeeChange(mo, "委托单审批退回");
        }
        mo.setApprovedBy(signer.getUsername());
        mo.setApprovedAt(time.now());
        mo.setApprovalNote(note);
        orders.save(mo);
        audit.log(req.approve() ? "批准委托单" : "退回委托单", mo.getMoNo(), "下单人 " + mo.getCreatedBy() + "，审批原因：" + mo.getApprovalReason(), note);
        return production.views(List.of(mo)).get(0);
    }
}
