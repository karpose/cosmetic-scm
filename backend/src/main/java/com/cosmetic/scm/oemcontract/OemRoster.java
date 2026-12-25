package com.cosmetic.scm.oemcontract;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.cosmetic.scm.attachment.AttachmentRepository;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.production.MfgOrderRepository.OemOrderSummary;
import com.cosmetic.scm.qms.SupplierAuditRepository;

/** 检查要点第 7 项。名录按成品和受托厂归并，管理档案按受托厂核对。 */
public final class OemRoster {

    private OemRoster() {
    }

    private record Key(Long factoryId, Long fgItemId) {
    }

    public record Archive(boolean qualification, boolean signedScan, boolean assessment) {
        @com.fasterxml.jackson.annotation.JsonProperty("complete")
        public boolean complete() {
            return qualification && signedScan && assessment;
        }
    }

    public record Contract(String contractNo, String extNo, LocalDate validFrom, LocalDate validTo, String state, String stageLabel) {
        public String description() {
            return state + "的合同 " + contractNo + (extNo == null || extNo.isBlank() ? "" : " / " + extNo)
                    + "（" + validFrom + " 至 " + validTo + ("全部工序".equals(stageLabel) ? "" : "，" + stageLabel) + "）";
        }
    }

    public record Row(Long fgItemId, String fgCode, String fgName, String filingNo, Long factoryId, String factoryName,
                      String address, String licenseNo, LocalDate licenseExpiry, String contact, boolean disabled,
                      List<Contract> contracts, LocalDate firstOrderDate, LocalDate lastOrderDate, long orderCount, Archive archive) {
        public String contractText() {
            return contracts.stream().map(Contract::description).collect(Collectors.joining("；"));
        }

        public List<String> missing() {
            List<String> gaps = new ArrayList<>();
            if (licenseNo == null || licenseNo.isBlank()) gaps.add("生产许可证编号");
            if (address == null || address.isBlank()) gaps.add("地址");
            if (contact == null || contact.isBlank()) gaps.add("联系方式");
            if (!archive.qualification()) gaps.add("资质文件");
            if (!archive.signedScan()) gaps.add("已签批合同扫描件");
            if (!archive.assessment()) gaps.add("供应商审核记录");
            return gaps;
        }
    }

    /** 页面按涉及的 id 批量取主数据，自查复用已加载的主数据。 */
    public static List<Row> load(OemContractRepository contracts, OemContractProductRepository products, MfgOrderRepository orders,
                                 AttachmentRepository attachments, SupplierAuditRepository audits,
                                 Function<Set<Long>, List<Item>> items, Function<Set<Long>, List<Partner>> partners, LocalDate today) {
        List<OemContract> signed = contracts.findByStatusInOrderById(OemContractTerms.APPROVED);
        Map<Long, OemContract> byId = signed.stream().collect(Collectors.toMap(OemContract::getId, Function.identity()));
        Map<Key, List<Contract>> byPair = new HashMap<>();
        for (var term : OemContractTerms.terms(signed, products)) {
            String state = term.inForce(today) ? "执行中" : term.terminatedAt() != null ? "已终止"
                    : term.validFrom().isAfter(today) ? "未开始" : "已到期";
            term.products().forEach((fg, stage) -> byPair.computeIfAbsent(new Key(term.factoryId(), fg), k -> new ArrayList<>())
                    .add(new Contract(term.contractNo(), byId.get(term.id()).getExtNo(), term.validFrom(), term.validTo(), state, stage.getLabel())));
        }
        Map<Key, OemOrderSummary> counts = new HashMap<>();
        for (var summary : orders.summarizeOemOrders()) {
            Key key = new Key(summary.getFactoryId(), summary.getFgItemId());
            counts.put(key, summary);
            byPair.putIfAbsent(key, List.of());
        }
        if (byPair.isEmpty()) {
            return List.of();
        }

        Set<Long> factories = byPair.keySet().stream().map(Key::factoryId).collect(Collectors.toSet());
        Set<Long> fgIds = byPair.keySet().stream().map(Key::fgItemId).collect(Collectors.toSet());
        Map<Long, Item> fg = items.apply(fgIds).stream().collect(Collectors.toMap(Item::getId, Function.identity()));
        Map<Long, Partner> factory = partners.apply(factories).stream().collect(Collectors.toMap(Partner::getId, Function.identity()));
        Set<Long> files = Set.copyOf(attachments.findOwnerIdsWithFiles(OwnerType.PARTNER, factories));
        Set<Long> scans = signed.isEmpty() ? Set.of() : attachments.findOwnerIdsWithFiles(OwnerType.OEM_CONTRACT, byId.keySet()).stream()
                .map(id -> byId.get(id).getFactoryId()).collect(Collectors.toSet());
        Set<Long> assessed = Set.copyOf(audits.auditedPartnerIds(factories));

        List<Row> rows = new ArrayList<>();
        byPair.forEach((key, list) -> {
            Item i = fg.get(key.fgItemId());
            Partner p = factory.get(key.factoryId());
            if (i == null || p == null) {
                return; // 主数据缺行（不应出现）时跳过，不让整张名录报错
            }
            OemOrderSummary s = counts.get(key);
            Archive archive = new Archive(files.contains(p.getId()), scans.contains(p.getId()), assessed.contains(p.getId()));
            rows.add(new Row(i.getId(), i.getCode(), i.getName(), i.getFilingNo(), p.getId(), p.getName(), p.getAddress(),
                    p.getLicenseNo(), p.getLicenseExpiry(), p.getContact(), !p.isQualified(), list,
                    s == null ? null : s.getFirstOrderAt().toLocalDate(), s == null ? null : s.getLastOrderAt().toLocalDate(),
                    s == null ? 0 : s.getOrderCount(), archive));
        });
        rows.sort(Comparator.comparing(Row::factoryName).thenComparing(Row::factoryId).thenComparing(Row::fgCode));
        return rows;
    }
}
