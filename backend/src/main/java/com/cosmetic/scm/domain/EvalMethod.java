package com.cosmetic.scm.domain;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 功效宣称评价方式，《化妆品功效宣称评价规范》附 1 的列。 */
@Getter
@RequiredArgsConstructor
public enum EvalMethod {
    HUMAN("人体功效评价试验"),
    CONSUMER("消费者使用测试"),
    LAB("实验室试验"),
    LITERATURE("文献资料或研究数据");

    private final String label;
}
