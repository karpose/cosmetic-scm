package com.cosmetic.scm.locks;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * “锁是事务第一句”只对由这个方法开启的事务有意义，所以切面必须在事务拦截器外层（事务拦截器默认是
 * LOWEST_PRECEDENCE，这里高一级），进入时还没有事务才检查。调用前已经有事务的（经销商审核、电商出库先锁
 * 自己的订单和客户再调 SalesService.create，或测试类上的 @Transactional）不检查：外层事务里改过的实体会在
 * 第一条查询前自动 flush，首条 SQL 是 UPDATE / INSERT，并不说明这个方法没先加锁。
 * 开启事务本身不经过 StatementInspector 发 SQL。
 */
@Aspect
@Order(Ordered.LOWEST_PRECEDENCE - 1)
public class LocksFirstAspect {
    @Around("@annotation(com.cosmetic.scm.common.LocksFirst)")
    public Object check(ProceedingJoinPoint call) throws Throwable {
        LocksFirstGuard.enter(call.getSignature().getDeclaringType().getSimpleName() + "." + call.getSignature().getName(),
                !TransactionSynchronizationManager.isActualTransactionActive());
        Throwable failure = null;
        try {
            return call.proceed();
        } catch (Throwable ex) {
            failure = ex;
            throw ex;
        } finally {
            LocksFirstGuard.exit(failure);
        }
    }
}
