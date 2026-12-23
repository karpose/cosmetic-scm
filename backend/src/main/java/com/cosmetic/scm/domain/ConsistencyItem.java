package com.cosmetic.scm.domain;

/** 生产一致性审核的内容。配方、工艺、标签是主体责任规定第十七条写明的，后两项按“等内容”补充，由质量部确认。 */
public enum ConsistencyItem {
    FORMULA("产品配方", "实际投产的配方和注册备案资料载明的一致"),
    PROCESS("生产工艺", "生产方的工艺规程和注册备案资料载明的工艺一致"),
    LABEL("产品标签", "实际使用的标签和注册备案资料载明的一致"),
    STANDARD("产品执行的标准", "出厂检验按注册备案资料载明的标准执行"),
    MAKER("生产企业信息", "实际生产企业的名称、地址和注册备案资料载明的一致");

    private final String label;
    private final String point;

    ConsistencyItem(String label, String point) {
        this.label = label;
        this.point = point;
    }

    public String getLabel() {
        return label;
    }

    public String getPoint() {
        return point;
    }
}
