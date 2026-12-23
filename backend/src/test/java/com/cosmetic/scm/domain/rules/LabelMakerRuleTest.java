package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.cosmetic.scm.domain.LabelMakerMark;
import com.cosmetic.scm.domain.rules.LabelMakerRule.Label;
import com.cosmetic.scm.domain.rules.LabelMakerRule.Maker;
import com.cosmetic.scm.domain.rules.LabelMakerRule.Status;

import org.junit.jupiter.api.Test;

class LabelMakerRuleTest {

    private static final Maker A = new Maker(1L, "甲厂", "甲路 1 号", "证 001");
    private static final Maker B = new Maker(2L, "乙厂", "乙路 2 号", "证 002");

    private static Label listed(String ref, boolean assumed, Maker... makers) {
        return new Label(ref, assumed, LabelMakerMark.LISTED, List.of(makers));
    }

    private static Status status(Label... labels) {
        return LabelMakerRule.check(A, List.of(labels)).status();
    }

    @Test
    void oneOfSeveralListedMakersIsEnoughAndPackagesWithoutMakerAreIgnored() {
        assertThat(status(listed("盒", false, B, A), new Label("瓶", false, LabelMakerMark.NONE, List.of()))).isEqualTo(Status.OK);
        assertThat(status(new Label("瓶", false, LabelMakerMark.NONE, List.of()))).isEqualTo(Status.NOT_LABELLED);
        assertThat(status()).isEqualTo(Status.NO_ARTWORK);
        assertThat(status(listed("盒", false, A), new Label("瓶", false, null, List.of()))).isEqualTo(Status.NOT_DECLARED);
    }

    @Test
    void onlyARecordedVersionCountsAsMisprinted() {
        assertThat(status(listed("盒", false, B))).isEqualTo(Status.MISMATCH);
        assertThat(status(listed("盒", true, B))).isEqualTo(Status.UNCERTAIN);
        // 一个对、一个错，按错的算；没登记的盖不住确定印错的
        var r = LabelMakerRule.check(A, List.of(listed("瓶", false, A), listed("盒", false, B), new Label("说明书", false, null, List.of())));
        assertThat(r.status()).isEqualTo(Status.MISMATCH);
        assertThat(r.details()).containsExactly("盒 标注的是乙厂");
    }

    @Test
    void changedNameAddressOrLicenseIsReportedButBlanksAndSpacesAreNot() {
        var moved = LabelMakerRule.check(A, List.of(listed("盒", false, new Maker(1L, "甲厂", "老地址", "证 001"))));
        assertThat(moved.status()).isEqualTo(Status.CHANGED);
        assertThat(moved.details().get(0)).contains("地址").contains("老地址").doesNotContain("名称");
        assertThat(LabelMakerRule.check(new Maker(1L, "甲厂", null, "证 001"), List.of(listed("盒", false, new Maker(1L, " 甲厂 ", " ", "证 001")))).status()).isEqualTo(Status.OK);
    }
}
