package com.cosmetic.scm.domain;

/** 采购改价的免签额度按什么算。 */
public enum RaiseFreeMode {
    /** 超过定标价或协议价都要签批。 */
    NONE,
    /** 整张单累计多付的金额（元，含税）。 */
    AMOUNT,
    /** 整张单累计多付的金额占基准金额的百分比。 */
    PCT
}
