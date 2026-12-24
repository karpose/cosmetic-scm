package com.cosmetic.scm.approvedlist;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.cosmetic.scm.domain.ApprovedMaterialStatus;
import com.cosmetic.scm.domain.rules.ApprovedSourceRule;
import com.cosmetic.scm.domain.rules.ApprovedSourceRule.State;
import com.cosmetic.scm.purchase.PurchaseRuleRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

/** 核对一批来源在不在合格物料供应商名录里。只读，只依赖仓库接口；下单、收货、检验放行、补货建议和名录页共用。 */
@Component
@RequiredArgsConstructor
public class ApprovedSources {

    private final ApprovedMaterialRepository entries;
    private final PurchaseRuleRepository rules;

    /** 采购规则：没列入名录的来源不能下单和放行。 */
    public boolean required() {
        return rules.current().isRequireListedSource();
    }

    public Checker ofSuppliers(Collection<Long> supplierIds) {
        return new Checker(supplierIds.isEmpty() ? List.of() : entries.findBySupplierIdInOrderById(supplierIds));
    }

    public Checker ofItems(Collection<Long> itemIds) {
        return new Checker(itemIds.isEmpty() ? List.of() : entries.findByItemIdInOrderById(itemIds));
    }

    /** 一次取出的名录记录，之后的核对不再查库。 */
    public static final class Checker {

        private final Map<String, List<ApprovedMaterial>> bySource;

        private Checker(List<ApprovedMaterial> list) {
            this.bySource = list.stream().collect(Collectors.groupingBy(a -> a.getSupplierId() + ":" + a.getItemId()));
        }

        private List<ApprovedMaterial> of(Long supplierId, Long itemId) {
            return bySource.getOrDefault(supplierId + ":" + itemId, List.of());
        }

        private List<ApprovedSourceRule.Entry> entries(Long supplierId, Long itemId) {
            return of(supplierId, itemId).stream().map(a -> new ApprovedSourceRule.Entry(a.getMakerName(), a.getStatus())).toList();
        }

        public State order(Long supplierId, Long itemId, String maker) {
            return ApprovedSourceRule.forOrder(entries(supplierId, itemId), maker);
        }

        public State batch(Long supplierId, Long itemId, String maker) {
            return ApprovedSourceRule.forBatch(entries(supplierId, itemId), maker);
        }

        /** 名录内的生产企业。 */
        public List<String> makers(Long supplierId, Long itemId) {
            return of(supplierId, itemId).stream().filter(a -> a.getStatus() == ApprovedMaterialStatus.APPROVED)
                    .map(ApprovedMaterial::getMakerName).distinct().toList();
        }

        /** 名录里在用的供应商，先签批的在前。 */
        public List<Long> suppliersOf(Long itemId) {
            return bySource.values().stream().flatMap(List::stream)
                    .filter(a -> a.getItemId().equals(itemId) && a.getStatus() == ApprovedMaterialStatus.APPROVED)
                    .sorted(java.util.Comparator.comparing(ApprovedMaterial::getSignedAt).thenComparing(ApprovedMaterial::getId))
                    .map(ApprovedMaterial::getSupplierId).distinct().toList();
        }

        /** 填写的名称和名录里的是同一家时，用名录里的写法；没填、名录里只有一家时就是那一家。 */
        public String makerFor(Long supplierId, Long itemId, String maker) {
            List<String> listed = makers(supplierId, itemId);
            String key = ApprovedSourceRule.makerKey(maker);
            if (key.isEmpty()) {
                return listed.size() == 1 ? listed.get(0) : null;
            }
            return listed.stream().filter(m -> ApprovedSourceRule.makerKey(m).equals(key)).findFirst().orElse(maker.trim());
        }

        /** 不在名录内的说明，在名录内的返回 null。 */
        public String text(State state, String supplierName, String itemName, Long supplierId, Long itemId, String maker) {
            String by = ApprovedSourceRule.makerKey(maker).isEmpty() ? "" : "（生产企业 " + maker.trim() + "）";
            String listed = "，名录内的是 " + String.join("、", makers(supplierId, itemId));
            return switch (state) {
                case LISTED -> null;
                case OTHER_MAKER -> itemName + by + " 不在合格物料供应商名录内" + listed;
                case MAKER_UNKNOWN -> itemName + " 没有登记生产企业" + listed;
                case PENDING -> supplierName + " 供应的 " + itemName + by + " 已登记名录，还没有签批";
                case REMOVED -> supplierName + " 供应的 " + itemName + by + " 已移出合格物料供应商名录";
                case NONE -> supplierName + " 供应的 " + itemName + by + " 没有列入合格物料供应商名录";
            };
        }
    }
}
