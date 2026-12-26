package com.cosmetic.scm.production;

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
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 自有生产的开关。只做委托生产的企业关着它：不能下自产工单、不用维护工艺路线，页面上也不出现。
 * 关闭不影响以前的记录；还有没完工的自产工单时不能关闭。
 */
@Service
@RequiredArgsConstructor
public class OwnProductionService {

    private static final List<MoStatus> OPEN = List.of(MoStatus.PLANNED, MoStatus.ISSUED);

    private final OwnProductionRepository settings;
    private final MfgOrderRepository orders;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record View(boolean enabled, String reason, String changedBy, LocalDateTime changedAt, long openOrders) {
    }

    public record ChangeReq(@NotNull(message = "请选择打开还是关闭") Boolean enabled,
                            @NotBlank(message = "请填写原因") @Size(max = 300) String reason,
                            @NotBlank(message = "请输入签批密码") String password) {
    }

    @Transactional(readOnly = true)
    public View view() {
        return toView(settings.current());
    }

    @Transactional
    @LocksFirst
    public View change(ChangeReq req, AppUser signer) {
        OwnProductionSetting s = settings.lockCurrent();
        boolean on = req.enabled();
        if (s.isEnabled() == on) {
            throw new BizException("自有生产已经是" + (on ? "打开" : "关闭") + "的");
        }
        long open = openOrders();
        if (!on && open > 0) {
            throw new BizException("还有 " + open + " 张自产工单没有完工，完工、取消或报废以后才能关闭自有生产");
        }
        s.setEnabled(on);
        s.setReason(req.reason().trim());
        s.setChangedBy(currentUser.usernameOrSystem());
        s.setChangedAt(time.now());
        settings.save(s);
        audit.log(on ? "打开自有生产" : "关闭自有生产", "自有生产", "签批人 " + signer.getDisplayName(), s.getReason());
        return toView(s);
    }

    /** 关着的时候不能做自产的事。action 写“下自产工单”“维护工艺路线”这类动作。 */
    public static void requireOn(OwnProductionSetting s, String action) {
        if (!s.isEnabled()) {
            throw new BizException("没有打开自有生产，不能" + action + "。自有工厂要生产的，请管理员在“生产与委托”页打开");
        }
    }

    private long openOrders() {
        return orders.countByMoTypeAndStatusIn(MoType.OWN, OPEN);
    }

    private View toView(OwnProductionSetting s) {
        return new View(s.isEnabled(), s.getReason(), s.getChangedBy(), s.getChangedAt(), openOrders());
    }
}
