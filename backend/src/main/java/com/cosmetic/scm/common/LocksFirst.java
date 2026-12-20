package com.cosmetic.scm.common;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记事务里第一条 SQL 必须是加锁查询（FOR UPDATE）的服务方法。
 * 生产环境无运行时行为，测试中由 com.cosmetic.scm.locks 包的检查器强制执行。
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface LocksFirst {
}
