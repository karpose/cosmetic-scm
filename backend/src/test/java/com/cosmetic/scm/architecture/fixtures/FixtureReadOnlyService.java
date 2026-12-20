package com.cosmetic.scm.architecture.fixtures;

import org.springframework.transaction.annotation.Transactional;

import java.util.function.Supplier;

@Transactional(readOnly = true)
public class FixtureReadOnlyService {
    private FixtureRepository repo;

    /** 违规：类上是只读事务。 */
    public Object readLocks(Long id) {
        return repo.lockById(id);
    }

    /** 违规：lambda 里调原生 FOR UPDATE。 */
    public Object readLocksInLambda(Long id) {
        Supplier<Object> s = () -> repo.lockNative(id);
        return s.get();
    }

    /** 合规：方法上改成写事务。 */
    @Transactional
    public Object writeLocks(Long id) {
        return repo.lockById(id);
    }

    /** 合规：只读事务里普通查询。 */
    public Object readPlain(Long id) {
        return repo.findPlain(id);
    }
}
