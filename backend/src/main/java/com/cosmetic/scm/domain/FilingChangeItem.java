package com.cosmetic.scm.domain;

/** 注册备案的变更事项，按《化妆品注册备案资料管理规定》第三十九至四十九条列。materials 是概括，具体以原文和平台要求为准。 */
public enum FilingChangeItem {
    PARTY("企业名称、住所（生产场地没变）", "第三十九条", "先在注册备案平台更新企业信息，再办理变更；标签上的名称、地址同时改"),
    NAME("产品名称", "第四十条", "改名理由，产品名称命名依据等资料"),
    FACTORY("生产企业、生产场地", "第四十一条", "拟变更场地生产的样品的微生物和理化检验报告；委托关系有变化的，受托生产企业要在平台上确认"),
    FORMULA("配方微小变化（原料来源改变等）", "第四十二条", "产品配方，变更原因和成分的使用目的，安全评估资料；执行的标准、标签跟着变的一并提交"),
    STANDARD("产品执行的标准", "第四十三条", "拟变更的执行标准；改工艺要微生物和理化检验报告，改使用方法要安全评估资料，延长使用期限要稳定性研究资料"),
    LABEL("标签样稿", "第四十四条", "拟变更的标签样稿；增加防晒标识、祛斑美白宣称的要相应的功效试验报告"),
    SAFETY("安全评估资料", "第四十五条", "拟变更的安全评估资料；评估人员变了的要新评估人员的信息"),
    CATEGORY("产品分类", "第四十六条", "按拟变更的分类补充或者更新资料"),
    REGISTRANT("注册人（合并、分立等）", "第四十七条", "合并、分立等证明文件，注册证归属无异议的声明和公证文件"),
    DOMESTIC_AGENT("境内责任人", "第四十八条", "境内责任人授权书、公证文件及质量安全责任承接声明"),
    OTHER("其他事项", "第四十九条", "变更事项的情况说明和相关资料");

    private final String label;
    private final String basis;
    private final String materials;

    FilingChangeItem(String label, String basis, String materials) {
        this.label = label;
        this.basis = basis;
        this.materials = materials;
    }

    public String getLabel() {
        return label;
    }

    public String getBasis() {
        return basis;
    }

    public String getMaterials() {
        return materials;
    }
}
