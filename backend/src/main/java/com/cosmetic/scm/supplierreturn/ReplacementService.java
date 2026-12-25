package com.cosmetic.scm.supplierreturn;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.SupplierReturnStatus;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.UserRepository;
import com.cosmetic.scm.supplierreturn.SupplierReturnService.ReturnView;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 供应商换货：改为换货、供应商回复到货日期、剩下的不换了。换来的货由 purchase/ReplacementReceiptService 收。
 * 不改原采购单的数量、状态和收货日期，准时率不受影响。对账也不用另外处理：退的照退货冲减，换来的批次放行后按原单价结算。
 */
@Service
@RequiredArgsConstructor
public class ReplacementService {

    private final SupplierReturnRepository returns;
    private final SupplierReturnService views;
    private final MasterLookup lookup;
    private final UserRepository users;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final TimeProvider time;

    public record StartReq(@NotNull(message = "请填写期望换货什么时候到") LocalDate expectedOn) {
    }

    /** 还没发货的只填到货日期，发货后再补物流。 */
    public record ReplyReq(@NotNull(message = "请填写换货什么时候到") LocalDate promisedOn, LocalDate shippedOn,
                           @Size(max = 60) String carrier, @Size(max = 60) String trackingNo) {
    }

    public record GiveUpReq(@NotBlank(message = "请写明不再换货的原因") @Size(max = 300) String reason) {
    }

    /** 还在等换货的，最该催的在前。 */
    @Transactional(readOnly = true)
    public List<ReturnView> open() {
        return views.views(returns.findAwaitingReplacement(SupplierReturnStatus.DONE)).stream()
                .sorted(java.util.Comparator.comparing((ReturnView r) -> r.replacement().dueOn()).thenComparing(ReturnView::id)).toList();
    }

    /** 退货时没选换货，后来和供应商谈好换货；或者说过不换、又同意换。 */
    @LocksFirst
    @Transactional
    public ReturnView start(Long id, StartReq req) {
        SupplierReturn r = returns.lockById(id).orElseThrow(() -> BizException.notFound("退供单"));
        if (r.getStatus() != SupplierReturnStatus.DONE) {
            throw new BizException("退供单 " + r.getReturnNo() + " 当前为" + r.getStatus().getLabel() + "，质量签批以后才能改为换货");
        }
        if (r.getHandling() != null) {
            throw new BizException("退回受托厂的成品不能换货");
        }
        if (r.awaitingReplacement()) {
            throw new BizException("退供单 " + r.getReturnNo() + " 已经在等换货");
        }
        if (r.replaceLeft().signum() == 0) {
            throw new BizException("退供单 " + r.getReturnNo() + " 已经全部换回");
        }
        views.requireFuture(req.expectedOn());
        r.setReplaceGoods(true);
        r.setReplaceExpectedOn(req.expectedOn());
        // 上一轮的回复和不换的原因留在审计里
        r.setReplacePromisedOn(null);
        r.clearReplaceShipping();
        r.setReplaceReplyBy(null);
        r.setReplaceReplyAt(null);
        r.setReplaceClosedBy(null);
        r.setReplaceClosedAt(null);
        r.setReplaceCloseReason(null);
        returns.save(r);
        audit.log("退供改为换货", r.getReturnNo(), supplier(r) + "，换 " + plain(r.replaceLeft()) + "，期望 " + req.expectedOn() + " 到");
        return views.views(List.of(r)).get(0);
    }

    /** 供应商门户：回复换货什么时候到，发货后补物流。 */
    @LocksFirst
    @Transactional
    public ReturnView reply(Long id, ReplyReq req) {
        SupplierReturn r = returns.lockById(id).orElseThrow(() -> BizException.notFound("退供单"));
        if (!currentUser.portalPartnerId().equals(r.getSupplierId()) || r.getStatus() != SupplierReturnStatus.DONE) {
            throw BizException.notFound("退供单");
        }
        save(r, req);
        audit.log("供应商回复换货", r.getReturnNo(), describe(r));
        return views.portalViews(List.of(r)).get(0);
    }

    /** 供应商没有启用的门户账号时，采购按对方的答复登记。 */
    @LocksFirst
    @Transactional
    public ReturnView registerReply(Long id, ReplyReq req) {
        SupplierReturn r = returns.lockById(id).orElseThrow(() -> BizException.notFound("退供单"));
        if (!users.partnersWithEnabledPortalRole(Role.SUPPLIER_PORTAL, Set.of(r.getSupplierId())).isEmpty()) {
            throw new BizException("供应商有启用的门户账号，请由供应商在门户回复");
        }
        save(r, req);
        audit.log("登记供应商换货回复", r.getReturnNo(), describe(r));
        return views.views(List.of(r)).get(0);
    }

    private void save(SupplierReturn r, ReplyReq req) {
        requireOpen(r);
        LocalDate today = time.today();
        if (req.promisedOn().isBefore(today) && !req.promisedOn().equals(r.getReplacePromisedOn())) {
            throw new BizException("换货到货日期不能早于今天");
        }
        String carrier = trim(req.carrier());
        String tracking = trim(req.trackingNo());
        if (req.shippedOn() == null && (carrier != null || tracking != null)) {
            throw new BizException("填了物流，请一起填写发货日期");
        }
        if (req.shippedOn() != null) {
            if (req.shippedOn().isAfter(today)) {
                throw new BizException("发货日期不能晚于今天");
            }
            if (req.shippedOn().isBefore(r.getSignedAt().toLocalDate())) {
                throw new BizException("发货日期不能早于退供签批日期 " + r.getSignedAt().toLocalDate());
            }
            if (carrier == null || tracking == null) {
                throw new BizException("已经发货的，请填写承运商和运单号");
            }
        }
        r.setReplacePromisedOn(req.promisedOn());
        r.setReplaceShippedOn(req.shippedOn());
        r.setReplaceCarrier(carrier);
        r.setReplaceTrackingNo(tracking);
        r.setReplaceReplyBy(currentUser.usernameOrSystem());
        r.setReplaceReplyAt(time.now());
        returns.save(r);
    }

    /** 剩下的不换了。货款不用另外处理：退掉的已经不计或冲减，换来的批次才按原单价结算。 */
    @LocksFirst
    @Transactional
    public ReturnView giveUp(Long id, GiveUpReq req) {
        SupplierReturn r = returns.lockById(id).orElseThrow(() -> BizException.notFound("退供单"));
        requireOpen(r);
        r.setReplaceClosedBy(currentUser.usernameOrSystem());
        r.setReplaceClosedAt(time.now());
        r.setReplaceCloseReason(req.reason().trim());
        returns.save(r);
        audit.log("不再换货", r.getReturnNo(), supplier(r) + "，已换回 " + plain(r.getReplacedQty()) + "，剩下 " + plain(r.replaceLeft()) + " 按退货冲减", r.getReplaceCloseReason());
        return views.views(List.of(r)).get(0);
    }

    private static void requireOpen(SupplierReturn r) {
        if (!r.awaitingReplacement()) {
            throw new BizException("退供单 " + r.getReturnNo() + " 没有在等的换货");
        }
    }

    private String describe(SupplierReturn r) {
        return supplier(r) + "，" + r.getReplacePromisedOn() + " 到货"
                + (r.getReplaceShippedOn() == null ? "" : "，" + r.getReplaceShippedOn() + " 已发出 " + r.getReplaceCarrier() + " " + r.getReplaceTrackingNo());
    }

    private String supplier(SupplierReturn r) {
        return lookup.partner(r.getSupplierId()).getName();
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String plain(java.math.BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
