package com.cosmetic.scm.audit;

import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.IntegrationSystem;
import com.cosmetic.scm.security.PriceAccess;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 审计日志与业务操作在同一事务里写入：业务失败回滚时日志也不会留下。 */
@Service
@RequiredArgsConstructor
public class AuditService {

    /** audit_log.detail 的列宽（V79），超出的截断。 */
    private static final int DETAIL_MAX = 4000;

    private static final String MASKED = "（含金额，当前岗位不可见）";

    /** 审计日志（查询、总览“最近操作”、导出）只给管理员、质量检验和质量安全负责人看，2026-12-20 用户确认。 */
    public static final String VIEW_ROLES = "hasAnyRole('ADMIN','QA','QSO')";

    private static final java.util.Set<String> VIEW_AUTHORITIES = java.util.Set.of("ROLE_ADMIN", "ROLE_QA", "ROLE_QSO");

    public static boolean viewAllowed() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> VIEW_AUTHORITIES.contains(a.getAuthority()));
    }

    // 历史记录只有金额标记，按操作名区分销售与采购，检索与展示使用同一份清单。
    private static final java.util.Set<String> SALES_ACTIONS = java.util.Set.of(
            "维护客户协议价", "启用客户协议价", "停用客户协议价", "更正出库单价", "补录出库单价",
            "生成客户应收对账单", "作废客户应收对账单", "登记销项发票", "审批客户应收对账单",
            "登记客户回款", "应收凭证回执", "应收凭证同步失败");

    private final AuditRepository repository;
    private final CurrentUser currentUser;
    private final TimeProvider time;

    @Transactional
    public void log(String action, String target, String detail) {
        log(action, target, detail, null);
    }

    @Transactional
    public void log(String action, String target, String detail, String reason) {
        write(action, target, detail, reason, false);
    }

    /** 内容里有价格或金额时用它：照常完整记录，读取时按销售或采购权限显示原文。 */
    @Transactional
    public void logMoney(String action, String target, String detail) {
        write(action, target, detail, null, true);
    }

    @Transactional
    public void logMoney(String action, String target, String detail, String reason) {
        write(action, target, detail, reason, true);
    }

    private void write(String action, String target, String detail, String reason, boolean money) {
        AuditLog a = new AuditLog();
        a.setMoneyRelated(money);
        a.setCreatedAt(time.now());
        Optional<AppUser> user = currentUser.find();
        a.setUserId(user.map(AppUser::getId).orElse(null));
        Optional<IntegrationSystem> integration = user.isPresent() ? Optional.empty() : currentUser.integrationSystem();
        a.setUsername(user.map(AppUser::getUsername).orElse(integration.map(IntegrationSystem::username).orElse("system")));
        a.setDisplayName(user.map(AppUser::getDisplayName).orElse(integration.map(IntegrationSystem::displayName).orElse("系统")));
        a.setAction(action);
        a.setTarget(truncate(target, 200));
        a.setDetail(truncate(detail, DETAIL_MAX));
        a.setReason(truncate(reason, 500));
        repository.save(a);
    }

    /** 登录这类请求还没有登录身份，操作人要明确传入，否则会记成“系统”。 */
    @Transactional
    public void logAs(AppUser user, String action, String detail) {
        AuditLog a = new AuditLog();
        a.setCreatedAt(time.now());
        a.setUserId(user.getId());
        a.setUsername(user.getUsername());
        a.setDisplayName(user.getDisplayName());
        a.setAction(action);
        a.setTarget(user.getUsername());
        a.setDetail(truncate(detail, DETAIL_MAX));
        repository.save(a);
    }

    @Transactional(readOnly = true)
    public List<AuditLog> list(String q, int limit) {
        PageRequest page = PageRequest.of(0, Math.max(1, Math.min(limit, 1000)));
        if (q == null || q.isBlank()) {
            return visible(repository.findAllByOrderByIdDesc(page));
        }
        return visible(repository.search(q.trim(), PriceAccess.allowed(), PriceAccess.salesAllowed(), SALES_ACTIONS, page));
    }

    /** 按日期范围（含首尾两天）查询，任何一端为空表示不限。limit 由调用方决定，不做 1000 条的截断。 */
    @Transactional(readOnly = true)
    public List<AuditLog> search(java.time.LocalDate from, java.time.LocalDate to, String q, int limit) {
        java.time.LocalDateTime start = from == null ? java.time.LocalDate.of(2000, 1, 1).atStartOfDay() : from.atStartOfDay();
        java.time.LocalDateTime end = to == null ? java.time.LocalDate.of(2999, 1, 1).atStartOfDay() : to.plusDays(1).atStartOfDay();
        return visible(repository.searchRange(start, end, q == null ? "" : q.trim(), PriceAccess.allowed(),
                PriceAccess.salesAllowed(), SALES_ACTIONS, PageRequest.of(0, Math.max(1, limit))));
    }

    /**
     * 没权限的人看到遮盖后的内容。返回副本，不能改查出来的实体：审计只增不改，改了可能被写回数据库。
     * 搜索也不匹配被遮盖的内容，否则能靠搜数字反推金额。
     */
    private static List<AuditLog> visible(List<AuditLog> rows) {
        boolean purchase = PriceAccess.allowed();
        boolean sales = PriceAccess.salesAllowed();
        if (purchase && sales) {
            return rows;
        }
        return rows.stream().map(a -> {
            if (!a.isMoneyRelated() || (SALES_ACTIONS.contains(a.getAction()) ? sales : purchase)) {
                return a;
            }
            AuditLog c = new AuditLog();
            c.setId(a.getId());
            c.setCreatedAt(a.getCreatedAt());
            c.setUserId(a.getUserId());
            c.setUsername(a.getUsername());
            c.setDisplayName(a.getDisplayName());
            c.setAction(a.getAction());
            c.setTarget(a.getTarget());
            c.setDetail(MASKED);
            c.setReason(a.getReason() == null ? null : MASKED);
            c.setMoneyRelated(true);
            return c;
        }).toList();
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
