package com.cosmetic.scm.domain;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 试验方法的来源，《化妆品功效宣称评价规范》第十五条；2026 年第 70 号公告第六条放宽了选择顺序。 */
@Getter
@RequiredArgsConstructor
public enum MethodSource {
    MANDATORY("强制性国家标准、技术规范"),
    OTHER_CN("其他国家标准、行业标准"),
    FOREIGN("国外法规、国际标准"),
    OTHER("技术指南、期刊或自建方法（已验证）"),
    NONE("没有做试验，只用文献或研究数据");

    private final String label;
}
