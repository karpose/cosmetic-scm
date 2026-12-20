/**
 * ArchitectureTest 的反例。只给静态分析用，从不运行。
 * 故意不加 @Service、@RestController，也不继承 Spring Data 的 Repository，免得被 Spring 测试上下文扫描进去。
 */
package com.cosmetic.scm.architecture.fixtures;
