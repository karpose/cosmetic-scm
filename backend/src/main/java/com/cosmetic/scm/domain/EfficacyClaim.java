package com.cosmetic.scm.domain;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 功效宣称，和要用什么方式评价。前面 26 项和“新功效”是《化妆品分类规则和分类目录》的功效类别，后面 5 项是特定宣称；
 * 评价要求照《化妆品功效宣称评价规范》第七至十三条和附 1。special 是《化妆品监督管理条例》第十六条的特殊化妆品。
 */
@Getter
@RequiredArgsConstructor
public enum EfficacyClaim {
    WHITENING("祛斑美白", Need.HUMAN_REGISTERED, true),
    SUNSCREEN("防晒", Need.HUMAN_REGISTERED, true),
    ANTI_HAIR_LOSS("防脱发", Need.HUMAN_REGISTERED, true),
    HAIR_DYE("染发", Need.EXEMPT, true),
    PERM("烫发", Need.EXEMPT, true),
    ACNE("祛痘", Need.HUMAN, false),
    NOURISHING("滋养", Need.HUMAN, false),
    REPAIRING("修护", Need.HUMAN, false),
    ANTI_WRINKLE("抗皱", Need.TRIAL, false),
    FIRMING("紧致", Need.TRIAL, false),
    SOOTHING("舒缓", Need.TRIAL, false),
    OIL_CONTROL("控油", Need.TRIAL, false),
    EXFOLIATING("去角质", Need.TRIAL, false),
    ANTI_BREAKAGE("防断发", Need.TRIAL, false),
    ANTI_DANDRUFF("去屑", Need.TRIAL, false),
    MOISTURIZING("保湿", Need.ANY, false),
    HAIR_CARE("护发", Need.ANY, false),
    CLEANSING("清洁", Need.EXEMPT, false),
    MAKEUP_REMOVAL("卸妆", Need.EXEMPT, false),
    MAKEUP("美容修饰", Need.EXEMPT, false),
    FRAGRANCE("芳香", Need.EXEMPT, false),
    DEODORANT("除臭", Need.EXEMPT, false),
    REFRESHING("爽身", Need.EXEMPT, false),
    COLOR_CARE("发色护理", Need.EXEMPT, false),
    DEPILATION("脱毛", Need.EXEMPT, false),
    SHAVING("辅助剃须剃毛", Need.EXEMPT, false),
    NEW_EFFICACY("新功效", Need.REGISTERED, true),
    SENSITIVE_SKIN("宣称适用敏感皮肤", Need.HUMAN_OR_CONSUMER, false),
    TEAR_FREE("宣称无泪配方", Need.HUMAN_OR_CONSUMER, false),
    INGREDIENT("宣称原料功效", Need.ANY, false),
    MILD("宣称温和（无刺激）", Need.TRIAL, false),
    QUANTIFIED("宣称量化指标（时间、统计数据等）", Need.TRIAL, false);

    private final String label;
    private final Need need;
    private final boolean special;

    @Getter
    @RequiredArgsConstructor
    public enum Need {
        EXEMPT("感官能直接识别，免于公布依据摘要，不要求登记评价"),
        ANY("四种方式任选一种以上"),
        TRIAL("人体功效评价试验、消费者使用测试、实验室试验至少一种，文献只能搭配使用"),
        HUMAN_OR_CONSUMER("人体功效评价试验或消费者使用测试"),
        HUMAN("必须做人体功效评价试验"),
        HUMAN_REGISTERED("必须由化妆品注册和备案检验机构按强制性国家标准、技术规范做人体功效评价试验"),
        REGISTERED("必须由化妆品注册和备案检验机构做功效评价试验");

        private final String label;
    }
}
