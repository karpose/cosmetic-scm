package com.cosmetic.scm.plm;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/** 配方内容的摘要，用来核对“备案审核时看到的配方”和“现在的配方”是不是同一份。和行的先后顺序无关。 */
final class FormulaDigest {

    private FormulaDigest() {
    }

    static String of(List<FormulaLine> lines) {
        String text = lines.stream()
                .map(l -> l.getItemId() + ":" + l.getQtyPer().stripTrailingZeros().toPlainString() + ":" + l.getSupplyMode()).sorted()
                .collect(Collectors.joining(","));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** V69 以前审核的备案没有存摘要，没法核对，按一致处理。 */
    static boolean matches(ProductFiling filing, List<FormulaLine> lines) {
        return filing.getReviewedFormula() == null || Objects.equals(filing.getReviewedFormula(), of(lines));
    }
}
