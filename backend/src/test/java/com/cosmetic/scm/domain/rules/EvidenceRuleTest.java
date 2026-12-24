package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;

import com.cosmetic.scm.domain.EfficacyClaim;
import com.cosmetic.scm.domain.EvalMethod;
import com.cosmetic.scm.domain.LabKind;
import com.cosmetic.scm.domain.MethodSource;
import com.cosmetic.scm.domain.TestCategory;
import com.cosmetic.scm.domain.TestOutcome;
import com.cosmetic.scm.domain.WaiverBasis;
import com.cosmetic.scm.domain.rules.EvidenceRule.Claimed;
import com.cosmetic.scm.domain.rules.EvidenceRule.Product;

import org.junit.jupiter.api.Test;

class EvidenceRuleTest {

    private static Claimed c(EfficacyClaim claim) {
        return new Claimed(claim, false, false);
    }

    private static Product product(boolean child, Claimed... claims) {
        return new Product(EvidenceRule.anySpecial(Arrays.asList(claims)), child, List.of(claims));
    }

    private static String test(Product p, LabKind lab) {
        return EvidenceRule.testProblem(p, TestCategory.MICRO_CHEM, TestOutcome.PASS, lab, null);
    }

    private static String waive(Product p, TestCategory category, WaiverBasis basis) {
        return EvidenceRule.testProblem(p, category, TestOutcome.WAIVED, null, basis);
    }

    private static String eval(Claimed claim, LabKind lab, MethodSource source, EvalMethod... methods) {
        return EvidenceRule.claimProblem(claim, List.of(methods), lab, source);
    }

    @Test
    void selfTestIsOnlyForLowRiskGeneralProducts() {
        assertThat(test(product(false, c(EfficacyClaim.MOISTURIZING)), LabKind.SELF)).isNull();
        assertThat(test(product(false, c(EfficacyClaim.ACNE)), LabKind.SELF)).contains("祛痘");
        assertThat(test(product(true, c(EfficacyClaim.MOISTURIZING)), LabKind.SELF)).contains("儿童");
        assertThat(test(product(false, c(EfficacyClaim.SUNSCREEN)), LabKind.SELF)).contains("特殊化妆品");
        assertThat(test(product(true, c(EfficacyClaim.SUNSCREEN)), LabKind.REGISTERED)).isNull();
        assertThat(test(product(false), LabKind.OTHER)).contains("注册和备案检验机构");
        assertThat(EvidenceRule.testProblem(product(false), TestCategory.MICRO_CHEM, TestOutcome.FAIL, LabKind.REGISTERED, null)).contains("不合格");
    }

    @Test
    void waiversFollowTheProductCategory() {
        Product general = product(false, c(EfficacyClaim.MOISTURIZING));
        assertThat(waive(general, TestCategory.MICRO_CHEM, WaiverBasis.NOT_REQUIRED)).contains("不能免");
        assertThat(waive(general, TestCategory.TOXICOLOGY, WaiverBasis.GENERAL_ASSESSED)).isNull();
        assertThat(waive(general, TestCategory.HUMAN_SAFETY, WaiverBasis.GENERAL_ASSESSED)).contains("只有毒理学试验");
        assertThat(waive(general, TestCategory.HUMAN_SAFETY, WaiverBasis.NOT_REQUIRED)).isNull();
        assertThat(waive(general, TestCategory.TOXICOLOGY, WaiverBasis.SPECIAL_ASSESSED)).isNotNull();
        assertThat(waive(product(true), TestCategory.TOXICOLOGY, WaiverBasis.GENERAL_ASSESSED)).contains("儿童");
        // 2026 年第 70 号公告第二条：烫发、非氧化型染发、仅物理遮盖的祛斑美白
        assertThat(waive(product(false, c(EfficacyClaim.PERM)), TestCategory.TOXICOLOGY, WaiverBasis.SPECIAL_ASSESSED)).isNull();
        assertThat(waive(product(false, c(EfficacyClaim.PERM)), TestCategory.TOXICOLOGY, WaiverBasis.GENERAL_ASSESSED)).contains("特殊化妆品");
        assertThat(waive(product(false, new Claimed(EfficacyClaim.WHITENING, true, false)), TestCategory.TOXICOLOGY, WaiverBasis.SPECIAL_ASSESSED)).isNull();
        assertThat(waive(product(false, c(EfficacyClaim.WHITENING)), TestCategory.TOXICOLOGY, WaiverBasis.SPECIAL_ASSESSED)).isNotNull();
        assertThat(waive(product(false, c(EfficacyClaim.PERM), c(EfficacyClaim.SUNSCREEN)), TestCategory.TOXICOLOGY, WaiverBasis.SPECIAL_ASSESSED)).isNotNull();
    }

    @Test
    void evaluationMethodFollowsAnnexOne() {
        // 保湿：文献也行
        assertThat(eval(c(EfficacyClaim.MOISTURIZING), LabKind.SELF, MethodSource.NONE, EvalMethod.LITERATURE)).isNull();
        // 抗皱：文献只能搭配
        assertThat(eval(c(EfficacyClaim.ANTI_WRINKLE), LabKind.SELF, MethodSource.NONE, EvalMethod.LITERATURE)).contains("文献只能搭配");
        assertThat(eval(c(EfficacyClaim.ANTI_WRINKLE), LabKind.OTHER, MethodSource.OTHER, EvalMethod.LAB, EvalMethod.LITERATURE)).isNull();
        // 敏感皮肤：实验室试验不行
        assertThat(eval(c(EfficacyClaim.SENSITIVE_SKIN), LabKind.OTHER, MethodSource.OTHER, EvalMethod.LAB)).isNotNull();
        assertThat(eval(c(EfficacyClaim.SENSITIVE_SKIN), LabKind.OTHER, MethodSource.OTHER, EvalMethod.CONSUMER)).isNull();
        // 修护：必须人体；只作用于头发的可以体外真发
        assertThat(eval(c(EfficacyClaim.REPAIRING), LabKind.OTHER, MethodSource.OTHER, EvalMethod.LAB)).contains("必须做人体功效评价试验");
        assertThat(eval(new Claimed(EfficacyClaim.REPAIRING, false, true), LabKind.OTHER, MethodSource.OTHER, EvalMethod.LAB)).isNull();
        // 防晒：人体、注册备案检验机构、强制性方法，缺一不可
        assertThat(eval(c(EfficacyClaim.SUNSCREEN), LabKind.OTHER, MethodSource.MANDATORY, EvalMethod.HUMAN)).contains("检验机构");
        assertThat(eval(c(EfficacyClaim.SUNSCREEN), LabKind.REGISTERED, MethodSource.OTHER_CN, EvalMethod.HUMAN)).contains("强制性国家标准");
        assertThat(eval(c(EfficacyClaim.SUNSCREEN), LabKind.REGISTERED, MethodSource.MANDATORY, EvalMethod.HUMAN)).isNull();
        assertThat(eval(c(EfficacyClaim.NEW_EFFICACY), LabKind.OTHER, MethodSource.OTHER, EvalMethod.HUMAN)).contains("检验机构");
        // 方法来源和有没有做试验要对得上
        assertThat(eval(c(EfficacyClaim.MOISTURIZING), LabKind.OTHER, MethodSource.NONE, EvalMethod.HUMAN)).contains("方法的来源");
        assertThat(eval(c(EfficacyClaim.MOISTURIZING), LabKind.OTHER, MethodSource.MANDATORY, EvalMethod.LITERATURE)).contains("没有做试验");
    }

    @Test
    void sensoryAndPhysicalClaimsAreExempt() {
        assertThat(c(EfficacyClaim.CLEANSING).exempt()).isTrue();
        assertThat(c(EfficacyClaim.EXFOLIATING).exempt()).isFalse();
        assertThat(new Claimed(EfficacyClaim.EXFOLIATING, true, false).exempt()).isTrue();
        assertThat(new Claimed(EfficacyClaim.SUNSCREEN, true, false).exempt()).isFalse();
    }
}
