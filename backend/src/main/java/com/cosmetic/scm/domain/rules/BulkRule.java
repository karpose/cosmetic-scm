package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;

/**
 * 分段委托：料体（半成品）按重量管理，用量从成品配方折算。纯 Java。
 * 配制 1 个单位料体用多少原料 = 每件用量 × 单位克数 ÷ 净含量；灌装 1 件用多少料体 = 净含量 ÷ 单位克数。
 */
public final class BulkRule {

    /** 折算保留 12 位并向下取整：需求量最后按 4 位向上取整，多出来的尾数会让 1000 变成 1000.0001。 */
    private static final int SCALE = 12;
    private static final BigDecimal KG = BigDecimal.valueOf(1000);

    private BulkRule() {
    }

    /** 半成品的单位只能是重量，返回每单位多少克。 */
    public static Optional<BigDecimal> grams(String unit) {
        return switch (unit == null ? "" : unit.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "g", "克" -> Optional.of(BigDecimal.ONE);
            case "kg", "千克", "公斤" -> Optional.of(KG);
            default -> Optional.empty();
        };
    }

    /** 配制 1 个单位料体要用的原料。 */
    public static BigDecimal rawPerUnit(BigDecimal qtyPerPiece, BigDecimal netG, BigDecimal unitGrams) {
        return qtyPerPiece.multiply(unitGrams).divide(netG, SCALE, RoundingMode.DOWN).stripTrailingZeros();
    }

    /** 灌装 1 件成品要用的料体。 */
    public static BigDecimal bulkPerPiece(BigDecimal netG, BigDecimal unitGrams) {
        return netG.divide(unitGrams, SCALE, RoundingMode.DOWN).stripTrailingZeros();
    }

    /** 料体能灌多少件，不足一件的不算。审批线按件数设，配制单按它折算。 */
    public static BigDecimal pieces(BigDecimal bulkQty, BigDecimal netG, BigDecimal unitGrams) {
        return bulkQty.multiply(unitGrams).divide(netG, 0, RoundingMode.DOWN);
    }

    /** 料体的使用期限：配制日期加天数，到期当天还能灌装。 */
    public static LocalDate useBy(LocalDate made, int days) {
        return made.plusDays(days);
    }

    /** 成品有效期按料体配制日期算时从哪天起：用了几批料体的取最早一批，不会比实际新。 */
    public static LocalDate shelfStart(LocalDate filled, Collection<LocalDate> made) {
        return made.stream().filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(filled);
    }

    /**
     * 灌装日期和料体对不对得上：不能早于配制，超过使用期限还没灌装的按不合格品处理（GMP 第四十四条第二款）。
     * 没有问题返回空。
     */
    public static Optional<String> fillingProblem(String batchNo, LocalDate filled, LocalDate made, LocalDate useBy) {
        if (made != null && filled.isBefore(made)) {
            return Optional.of("灌装日期 " + filled + " 早于料体 " + batchNo + " 的配制日期 " + made + "，请核对");
        }
        if (useBy != null && filled.isAfter(useBy)) {
            return Optional.of("料体 " + batchNo + " 的使用期限到 " + useBy + "，灌装日期 " + filled + " 已经超过，按不合格品处理，不能入库。日期没错的，请登记损耗或整批报废");
        }
        return Optional.empty();
    }
}
