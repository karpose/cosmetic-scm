package com.cosmetic.scm.common;

import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** QMS 与受托生产在线管控策略：质量安全负责人签批开启后即生效，与部署端开关取或（可加严，不削弱部署强校验）。 */
@Component
@RequiredArgsConstructor
public class QmsPolicies {

    private final JdbcTemplate jdbc;

    public boolean enabled(String code) {
        return enabled(code, false);
    }

    public boolean enabled(String code, boolean defaultValue) {
        List<Boolean> list = jdbc.query("select enforced from qms_policy where policy_code = ?", (r, i) -> r.getBoolean(1), code);
        return list.isEmpty() ? defaultValue : Boolean.TRUE.equals(list.get(0));
    }
}
