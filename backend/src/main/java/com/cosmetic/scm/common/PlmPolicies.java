package com.cosmetic.scm.common;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 质量签批可以加严，不能关闭部署端已强制的规则。 */
@Component
@RequiredArgsConstructor
public class PlmPolicies {
    private final JdbcTemplate jdbc;

    public boolean enabled(String code) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select enforced from plm_policy where policy_code=?", Boolean.class, code));
    }
}
