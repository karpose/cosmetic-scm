package com.cosmetic.scm.plm;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import com.cosmetic.scm.domain.FormulaStatus;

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

    static Map<Long, String> byVersion(FormulaLineRepository lines, Collection<Long> ids) {
        return ids.isEmpty() ? Map.of() : lines.findByVersionIdIn(ids).stream().collect(Collectors.groupingBy(
                FormulaLine::getVersionId, Collectors.collectingAndThen(Collectors.toList(), FormulaDigest::of)));
    }

    /** 没有摘要的历史记录，只有登记时配方已经签批、内容不可再改，才可沿用。 */
    static boolean supports(String snapshot, LocalDateTime recorded, FormulaVersion version, String current) {
        if (version == null || version.getStatus() == FormulaStatus.DISCARDED) {
            return false;
        }
        return snapshot != null ? snapshot.equals(current)
                : version.getApprovedAt() != null && recorded != null && recorded.isAfter(version.getApprovedAt());
    }

    /** V69 以前审核的备案没有存摘要，没法核对，按一致处理。 */
    static boolean matches(ProductFiling filing, List<FormulaLine> lines) {
        return filing.getReviewedFormula() == null || Objects.equals(filing.getReviewedFormula(), of(lines));
    }
}
