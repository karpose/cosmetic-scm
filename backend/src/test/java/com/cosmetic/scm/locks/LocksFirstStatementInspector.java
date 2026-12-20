package com.cosmetic.scm.locks;

import java.util.regex.Pattern;

import org.hibernate.resource.jdbc.spi.StatementInspector;

final class LocksFirstStatementInspector implements StatementInspector {
    private static final Pattern FOR_UPDATE = Pattern.compile("\\bfor\\s+update\\b", Pattern.CASE_INSENSITIVE);

    @Override
    public String inspect(String sql) {
        LocksFirstGuard guard = LocksFirstGuard.awaitingFirstSql();
        if (guard != null) {
            guard.inspected(sql, FOR_UPDATE.matcher(sql).find());
        }
        return sql;
    }
}
