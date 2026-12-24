package com.cosmetic.scm.domain.rules;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.domain.EfficacyClaim;
import com.cosmetic.scm.domain.EfficacyClaim.Need;
import com.cosmetic.scm.domain.EvalMethod;
import com.cosmetic.scm.domain.LabKind;
import com.cosmetic.scm.domain.MethodSource;
import com.cosmetic.scm.domain.TestCategory;
import com.cosmetic.scm.domain.TestOutcome;
import com.cosmetic.scm.domain.WaiverBasis;

/**
 * 检验报告和功效依据够不够用。只判断法规写明的条件（谁出具、用什么方式、什么情况可以免），不判断报告内容对不对。
 * 返回一句说明问题的话，没有问题返回 null。不依赖框架，有单元测试。
 */
public final class EvidenceRule {

    /** 2023 年第 13 号公告：宣称这些功效的普通化妆品不能用自检报告。 */
    private static final Set<EfficacyClaim> NO_SELF_TEST = EnumSet.of(EfficacyClaim.ACNE, EfficacyClaim.NOURISHING, EfficacyClaim.REPAIRING,
            EfficacyClaim.ANTI_WRINKLE, EfficacyClaim.ANTI_DANDRUFF, EfficacyClaim.DEODORANT);
    /** 标签上写明只有物理作用就可以免的。 */
    public static final Set<EfficacyClaim> PHYSICAL = EnumSet.of(EfficacyClaim.WHITENING, EfficacyClaim.EXFOLIATING, EfficacyClaim.NEW_EFFICACY);
    /** 只作用于头发时可以用体外真发评价的（附 1 注释 ②）。 */
    public static final Set<EfficacyClaim> HAIR = EnumSet.of(EfficacyClaim.NOURISHING, EfficacyClaim.REPAIRING);
    /** 要写明具体内容的。 */
    public static final Set<EfficacyClaim> NEEDS_DETAIL = EnumSet.of(EfficacyClaim.NEW_EFFICACY, EfficacyClaim.INGREDIENT, EfficacyClaim.QUANTIFIED);
    private static final Set<EvalMethod> TRIALS = EnumSet.of(EvalMethod.HUMAN, EvalMethod.CONSUMER, EvalMethod.LAB);

    private EvidenceRule() {
    }

    public record Claimed(EfficacyClaim claim, boolean physicalOnly, boolean hairOnly) {
        /** 免于评价：感官能直接识别，或者标签上写明只有物理作用。 */
        public boolean exempt() {
            return claim.getNeed() == Need.EXEMPT || physicalOnly && PHYSICAL.contains(claim);
        }

        public String requirement() {
            if (exempt()) {
                return claim.getNeed() == Need.EXEMPT ? Need.EXEMPT.getLabel() : "标签上写明仅具物理作用，免于评价";
            }
            return hairOnly && HAIR.contains(claim) ? "人体功效评价试验，或体外真发试验" : claim.getNeed().getLabel();
        }
    }

    /** special：注册或在办注册的特殊化妆品，或者宣称了特殊化妆品的功效；child：儿童护肤类。 */
    public record Product(boolean special, boolean child, Collection<Claimed> claims) {
    }

    public static boolean anySpecial(Collection<Claimed> claims) {
        return claims.stream().anyMatch(c -> c.claim().isSpecial());
    }

    public static String testProblem(Product p, TestCategory category, TestOutcome outcome, LabKind lab, WaiverBasis basis) {
        if (outcome == TestOutcome.FAIL) {
            return category.getLabel() + "不合格";
        }
        if (outcome == TestOutcome.WAIVED) {
            return waiverProblem(p, category, basis);
        }
        if (lab == LabKind.OTHER) {
            return category.getLabel() + "报告要由化妆品注册和备案检验机构出具（符合条件的普通化妆品可以自检）";
        }
        if (lab != LabKind.SELF) {
            return null;
        }
        if (p.special()) {
            return "特殊化妆品不能用自检报告，" + category.getLabel() + "要由化妆品注册和备案检验机构出具";
        }
        if (p.child()) {
            return "儿童化妆品不能用自检报告，" + category.getLabel() + "要由化妆品注册和备案检验机构出具";
        }
        List<String> bad = p.claims().stream().map(Claimed::claim).filter(NO_SELF_TEST::contains).map(EfficacyClaim::getLabel).toList();
        return bad.isEmpty() ? null : "宣称" + String.join("、", bad) + "的产品不能用自检报告，" + category.getLabel() + "要由化妆品注册和备案检验机构出具";
    }

    private static String waiverProblem(Product p, TestCategory category, WaiverBasis basis) {
        if (category == TestCategory.MICRO_CHEM) {
            return "微生物与理化检验不能免";
        }
        if (basis == WaiverBasis.NOT_REQUIRED) {
            return null;
        }
        if (category != TestCategory.TOXICOLOGY) {
            return "按安全评估免于提交的只有毒理学试验，" + category.getLabel() + "请选“不需要做”";
        }
        if (basis == WaiverBasis.GENERAL_ASSESSED) {
            return p.child() ? "儿童化妆品不能免毒理学试验" : p.special() ? "这是特殊化妆品，不能按普通化妆品免毒理学试验" : null;
        }
        boolean allowed = p.special() && p.claims().stream().filter(c -> c.claim().isSpecial()).allMatch(c -> c.claim() == EfficacyClaim.PERM
                || c.claim() == EfficacyClaim.HAIR_DYE || c.claim() == EfficacyClaim.WHITENING && c.physicalOnly()) && anySpecial(p.claims());
        return allowed ? null : "特殊化妆品只有烫发、非氧化型染发和仅物理遮盖的祛斑美白可以免毒理学试验";
    }

    /** 一条功效依据能不能支持这个宣称。 */
    public static String claimProblem(Claimed c, Collection<EvalMethod> methods, LabKind lab, MethodSource source) {
        String name = c.claim().getLabel();
        boolean trial = methods.stream().anyMatch(TRIALS::contains);
        if (trial == (source == MethodSource.NONE)) {
            return trial ? name + "做了试验，请选试验方法的来源" : name + "没有做试验，方法来源请选“没有做试验”";
        }
        if (c.exempt()) {
            return null;
        }
        boolean human = methods.contains(EvalMethod.HUMAN);
        boolean ok = switch (c.claim().getNeed()) {
            case EXEMPT -> true;
            case ANY -> !methods.isEmpty();
            case TRIAL, REGISTERED -> trial;
            case HUMAN_OR_CONSUMER -> human || methods.contains(EvalMethod.CONSUMER);
            case HUMAN -> human || c.hairOnly() && HAIR.contains(c.claim()) && methods.contains(EvalMethod.LAB);
            case HUMAN_REGISTERED -> human;
        };
        if (!ok) {
            return name + "：" + c.requirement() + "，现在只有" + methods.stream().map(EvalMethod::getLabel).collect(Collectors.joining("、"));
        }
        if ((c.claim().getNeed() == Need.HUMAN_REGISTERED || c.claim().getNeed() == Need.REGISTERED) && lab != LabKind.REGISTERED) {
            return name + "的评价报告要由化妆品注册和备案检验机构出具";
        }
        if (c.claim().getNeed() == Need.HUMAN_REGISTERED && source != MethodSource.MANDATORY) {
            return name + "要按强制性国家标准、技术规范规定的方法做";
        }
        return null;
    }
}
