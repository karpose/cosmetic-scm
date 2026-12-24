package com.cosmetic.scm.domain.rules;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;

import com.cosmetic.scm.domain.ApprovedMaterialStatus;

/** 一种物料从某家供应商买、由某家企业生产，在不在合格物料供应商名录里。 */
public final class ApprovedSourceRule {

    private ApprovedSourceRule() {
    }

    public enum State {
        LISTED("在名录内"),
        OTHER_MAKER("生产企业不在名录内"),
        MAKER_UNKNOWN("没有登记生产企业"),
        PENDING("名录待签批"),
        REMOVED("已移出名录"),
        NONE("不在名录内");

        private final String label;

        State(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    /** 名录里同一供应商、同一物料的一条记录。 */
    public record Entry(String maker, ApprovedMaterialStatus status) {
    }

    /** 企业名称按这个比较：不分全角半角、大小写，不计空格。 */
    public static String makerKey(String name) {
        return name == null ? "" : Normalizer.normalize(name, Normalizer.Form.NFKD).replaceAll("[\\p{M}\\s]", "").toLowerCase(Locale.ROOT);
    }

    /**
     * 下单时：没指定生产企业的，这家供应商有任何一条在名录内就算在。
     *
     * @param entries 同一供应商、同一物料的全部记录
     */
    public static State forOrder(List<Entry> entries, String maker) {
        String key = makerKey(maker);
        List<Entry> same = key.isEmpty() ? entries : entries.stream().filter(e -> makerKey(e.maker()).equals(key)).toList();
        if (has(same, ApprovedMaterialStatus.APPROVED)) {
            return State.LISTED;
        }
        if (has(same, ApprovedMaterialStatus.RETIRED)) {
            return State.REMOVED;
        }
        if (has(same, ApprovedMaterialStatus.PENDING)) {
            return State.PENDING;
        }
        return has(entries, ApprovedMaterialStatus.APPROVED) ? State.OTHER_MAKER : State.NONE;
    }

    /** 到货的批次：要知道是谁生产的，名录里有这家供应商但批次没登记生产企业的，核对不了。 */
    public static State forBatch(List<Entry> entries, String maker) {
        State s = forOrder(entries, maker);
        return s == State.LISTED && makerKey(maker).isEmpty() ? State.MAKER_UNKNOWN : s;
    }

    /** 质量部门移出名录的一律不能再下单；其他不在名录的看采购规则。 */
    public static boolean blocksOrder(State state, boolean requireListed) {
        return state == State.REMOVED || (requireListed && state != State.LISTED);
    }

    /** 已经到货的只看采购规则：没打开时能不能用由质量部门判断。 */
    public static boolean blocksRelease(State state, boolean requireListed) {
        return requireListed && state != State.LISTED;
    }

    private static boolean has(List<Entry> entries, ApprovedMaterialStatus status) {
        return entries.stream().anyMatch(e -> e.status() == status);
    }
}
