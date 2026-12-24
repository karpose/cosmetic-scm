package com.cosmetic.scm.plm;

import java.util.Arrays;
import java.util.List;

import com.cosmetic.scm.domain.EfficacyClaim;
import com.cosmetic.scm.domain.EvalMethod;
import com.cosmetic.scm.domain.LabKind;
import com.cosmetic.scm.domain.MethodSource;
import com.cosmetic.scm.domain.TestCategory;
import com.cosmetic.scm.domain.WaiverBasis;
import com.cosmetic.scm.domain.rules.EvidenceRule;

/** 登记宣称、检验报告和功效依据时的选项，页面不另写一份。 */
public record EvidenceOptions(List<ClaimOption> claims, List<Option> categories, List<Option> labs, List<Option> waivers, List<Option> methods, List<Option> sources) {

    public record Option(String value, String label) {
    }

    public record ClaimOption(EfficacyClaim value, String label, String requirement, boolean special, boolean physical, boolean hair, boolean needsDetail) {
    }

    static final EvidenceOptions ALL = new EvidenceOptions(
            Arrays.stream(EfficacyClaim.values()).map(c -> new ClaimOption(c, c.getLabel(), c.getNeed().getLabel(), c.isSpecial(), EvidenceRule.PHYSICAL.contains(c),
                    EvidenceRule.HAIR.contains(c), EvidenceRule.NEEDS_DETAIL.contains(c))).toList(),
            Arrays.stream(TestCategory.values()).map(x -> new Option(x.name(), x.getLabel())).toList(),
            Arrays.stream(LabKind.values()).map(x -> new Option(x.name(), x.getLabel())).toList(),
            Arrays.stream(WaiverBasis.values()).map(x -> new Option(x.name(), x.getLabel())).toList(),
            Arrays.stream(EvalMethod.values()).map(x -> new Option(x.name(), x.getLabel())).toList(),
            Arrays.stream(MethodSource.values()).map(x -> new Option(x.name(), x.getLabel())).toList());
}
