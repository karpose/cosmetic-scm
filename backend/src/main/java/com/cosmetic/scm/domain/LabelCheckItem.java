package com.cosmetic.scm.domain;

/**
 * 标签审核清单，按《化妆品标签管理办法》（2022-05-01 施行）第五至七条、第十九条的原文列。
 * 一个包材可能只标一部分内容，所以第七条的各项可以选“本包材不标注”并写明标在哪里；一致性、清晰规范和禁止标注内容必须审核。
 */
public enum LabelCheckItem {
    NAME("产品中文名称", "第七条第一项、第九条", "与注册备案一致；在可视面显著位置标注，至少一处用引导语引出", true, true),
    REG_NO("特殊化妆品注册证书编号", "第七条第一项", "国家药监局核发的编号；普通化妆品选不标注", true, false),
    REGISTRANT("注册人、备案人的名称和地址", "第七条第二项、第十条", "与注册证或备案信息一致，用引导语引出；境外企业同时标注境内责任人", true, true),
    MANUFACTURER("生产企业的名称、地址和生产许可证编号", "第七条第三项、第十条", "是完成最后一道接触内容物工序的企业；标注多家的要能指明具体是哪一家", true, true),
    STANDARD("产品执行的标准编号", "第七条第四项、第十一条", "用引导语引出", true, true),
    INGREDIENTS("全成分", "第七条第五项、第十二条", "与生效配方一致，按含量降序，不超过 0.1% 的列在“其他微量成分”", true, true),
    NET("净含量", "第七条第六项、第十三条", "用法定计量单位，标在展示面", true, true),
    EXPIRY("使用期限", "第七条第七项、第十四条", "生产日期和保质期，或生产批号和限期使用日期；喷印位置已留出", true, true),
    USAGE("使用方法", "第七条第八项、第十五条", "可以标在可视面或说明书", true, true),
    WARNING("安全警示用语", "第七条第九项、第十六条", "按限用、准用组分和适用人群的要求，用“注意”或“警告”引出；没有要求的选不标注并说明", true, false),
    OTHER("其他法定应标注内容", "第七条第十项", "法律、行政法规和强制性国家标准规定的其他内容；没有的选不标注并说明", true, false),
    INNER_PACK("内包装上的产品名称和使用期限", "第七条第二款", "有包装盒的产品，直接接触内容物的容器上也要标注", true, false),
    CONSISTENT("与注册备案资料一致", "第五条", "标签内容与注册或备案的相关内容一致", false, false),
    LEGIBLE("规范汉字、字号和清晰度", "第五条、第六条", "用规范汉字，外文有对应解释且字号不大于汉字，清晰易认", false, false),
    PROHIBITED("没有禁止标注的内容", "第十九条", "没有明示或暗示医疗作用、虚假夸大、断言保证等第十九条禁止的内容", false, false);

    private final String label;
    private final String basis;
    private final String hint;
    private final boolean canOmit;
    private final boolean mustAppear;

    LabelCheckItem(String label, String basis, String hint, boolean canOmit, boolean mustAppear) {
        this.label = label;
        this.basis = basis;
        this.hint = hint;
        this.canOmit = canOmit;
        this.mustAppear = mustAppear;
    }

    public String getLabel() {
        return label;
    }

    public String getBasis() {
        return basis;
    }

    public String getHint() {
        return hint;
    }

    /** 可以选“本包材不标注”。 */
    public boolean canOmit() {
        return canOmit;
    }

    /** 整个产品的标签（各包材合起来）一定要有的内容。 */
    public boolean mustAppear() {
        return mustAppear;
    }
}
