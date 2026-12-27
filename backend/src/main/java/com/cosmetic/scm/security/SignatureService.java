package com.cosmetic.scm.security;

import java.time.LocalDate;
import java.util.List;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.QsoDuty;
import com.cosmetic.scm.domain.Role;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * 电子签名：放行、拒收、冻结等关键签批要求签批人再次输入本人密码，
 * 确保“谁签的”可追溯（《化妆品生产质量管理规范》附 1 电子记录要求）。
 * 涉及质量安全负责人（QSO）专属签批时，通过 {@link #verifyQso(String, QsoDuty)} 校验任职档案与授权范围。
 */
@Service
@RequiredArgsConstructor
public class SignatureService {

    private final CurrentUser currentUser;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbc;
    private final TimeProvider time;

    public AppUser verify(String password) {
        AppUser user = currentUser.get();
        if (password == null || password.isBlank() || !passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new BizException("签批密码不正确");
        }
        return user;
    }

    /**
     * QSO 签批强校验：当系统已登记现任质量安全负责人且在线策略 QSO_ENFORCE_AUTHORITY 开启时，
     * 现任质量安全负责人可执行全部 QSO 签批；协助履职被授权人仅可在有效期内执行被授权的 {@link QsoDuty} 事项；
     * 不可授权的核心职责（requiredDuty 为 null）仅限现任质量安全负责人本人签批。
     */
    public AppUser verifyQso(String password, QsoDuty requiredDuty) {
        AppUser user = verify(password);
        if (!user.hasRole(Role.QSO)) {
            throw new BizException("当前账号没有质量安全负责人角色，不能执行此签批");
        }
        List<Boolean> policy = jdbc.query("select enforced from qms_policy where policy_code = 'QSO_ENFORCE_AUTHORITY'",
                (rs, i) -> rs.getBoolean(1));
        if (!policy.isEmpty() && Boolean.FALSE.equals(policy.get(0))) {
            return user;
        }
        List<String> currentQso = jdbc.query("select username from qso_appointment where status = 'ACTIVE'",
                (rs, i) -> rs.getString(1));
        if (currentQso.isEmpty()) {
            // 上线初期尚未登记现任任职时，沿用角色控制，避免阻塞初始化流程
            return user;
        }
        if (currentQso.contains(user.getUsername())) {
            return user;
        }
        if (requiredDuty == null) {
            throw new BizException("此项属于质量安全负责人不可授权的核心职责，必须由现任质量安全负责人本人签批");
        }
        LocalDate today = time.today();
        List<String> dutiesList = jdbc.query(
                "select duties from qso_delegation where delegate_username = ? and status = 'ACTIVE' and valid_from <= ? and valid_to >= ?",
                (rs, i) -> rs.getString(1), user.getUsername(), today, today);
        boolean authorized = dutiesList.stream()
                .filter(s -> s != null && !s.isBlank())
                .anyMatch(s -> List.of(s.split(",")).contains(requiredDuty.name()));
        if (!authorized) {
            throw new BizException("当前账号不是现任质量安全负责人，且没有涵盖“" + requiredDuty.getLabel() + "”的有效协助履职授权，不能签批");
        }
        return user;
    }
}
