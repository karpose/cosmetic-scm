package com.cosmetic.scm.locks;

final class LocksFirstGuard {
    private static final ThreadLocal<LocksFirstGuard> CURRENT = new ThreadLocal<>();

    private final String method;
    private int depth;
    private boolean waiting;
    private AssertionError violation;

    private LocksFirstGuard(String method, boolean check) {
        this.method = method;
        this.waiting = check;
    }

    /**
     * 进入标注方法。只有最外层调用决定是否检查：check 为 false（调用前已经有事务）时整个调用都不检查，
     * 嵌套的标注方法也不会重新开始检查。
     */
    static void enter(String method, boolean check) {
        LocksFirstGuard guard = CURRENT.get();
        if (guard == null) {
            guard = new LocksFirstGuard(method, check);
            CURRENT.set(guard);
        }
        guard.depth++;
    }

    static LocksFirstGuard awaitingFirstSql() {
        LocksFirstGuard guard = CURRENT.get();
        return guard != null && guard.waiting ? guard : null;
    }

    void inspected(String sql, boolean locked) {
        waiting = false;
        if (!locked) {
            violation = new AssertionError(method + " 的首条 SQL 必须包含 FOR UPDATE，实际为 " + sql);
        }
    }

    static void exit(Throwable failure) {
        LocksFirstGuard guard = CURRENT.get();
        if (--guard.depth > 0) {
            return;
        }
        CURRENT.remove();
        if (guard.violation != null) {
            if (failure != null) {
                guard.violation.addSuppressed(failure);
            }
            throw guard.violation;
        }
    }
}
