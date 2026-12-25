package com.cosmetic.scm.sourcing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.FieldDiff;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.Qty;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterImportService.ImportResult;
import com.cosmetic.scm.master.MasterImportService.RowError;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.security.CurrentUser;

import jakarta.validation.Validator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 采购周期、起订量和订货倍数的登记、导入和查询，并按最近一年的实际到货和完工算出真实周期供对照。 */
@Service
@RequiredArgsConstructor
public class SupplyTermService {

    static final int HISTORY_MONTHS = 12;
    private static final String NOT_YOURS = "供应商的采购周期由采购登记，生产部只能登记生产方的";

    private final SupplyTermRepository terms;
    private final PartnerRepository partners;
    private final ItemRepository items;
    private final MasterLookup lookup;
    private final Validator validator;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record TermReq(@Min(value = 0, message = "周期不能为负") @Max(value = 730, message = "周期最多 730 天") Integer leadDays,
                          @Positive(message = "起订量要大于 0") @Qty BigDecimal minOrderQty,
                          @Positive(message = "订货倍数要大于 0") @Qty BigDecimal orderMultiple,
                          @Size(max = 300, message = "备注最多 300 字") String note) {
    }

    /** 只有几个数，下单页面和补货建议核对用。 */
    public record TermView(Long partnerId, Long itemId, Integer leadDays, BigDecimal minOrderQty, BigDecimal orderMultiple) {
        static TermView of(SupplyTerm t) {
            return new TermView(t.getPartnerId(), t.getItemId(), t.getLeadDays(), t.getMinOrderQty(), t.getOrderMultiple());
        }
    }

    /**
     * registered 为假的是最近一年买过（做过）、还没登记的来源。
     * actualCount 实际到货（完工）的单数，actualAvg 平均几天（向上取整），actualMax 最长几天；slower：实际平均比登记的长。
     */
    public record TermRow(Long partnerId, String partnerCode, String partnerName, PartnerKind partnerKind, Long itemId, String itemCode, String itemName,
                          String unit, boolean registered, Integer leadDays, BigDecimal minOrderQty, BigDecimal orderMultiple, String note,
                          String updatedBy, LocalDateTime updatedAt, int actualCount, Integer actualAvg, Integer actualMax, boolean slower) {
    }

    public record ImportReq(@NotEmpty(message = "没有可导入的行") @Size(max = 2000, message = "一次最多导入 2000 行，请分成几个文件") List<RowReq> rows, boolean dryRun) {
    }

    public record RowReq(String partnerCode, String itemCode, Integer leadDays, BigDecimal minOrderQty, BigDecimal orderMultiple, String note) {
    }

    private record Actual(int count, int avg, int max) {
    }

    // ---------- 查询 ----------

    @Transactional(readOnly = true)
    public List<TermView> lookup(Collection<Long> itemIds) {
        return itemIds.isEmpty() ? List.of() : terms.findByItemIdIn(itemIds).stream().map(TermView::of).toList();
    }

    @Transactional(readOnly = true)
    public List<TermRow> list() {
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, Item> im = lookup.itemMap();
        Map<String, Actual> actual = actuals();
        Map<String, TermRow> rows = new LinkedHashMap<>();
        for (SupplyTerm t : terms.findAllByOrderByPartnerIdAscItemIdAsc()) {
            String key = key(t.getPartnerId(), t.getItemId());
            rows.put(key, row(pm.get(t.getPartnerId()), im.get(t.getItemId()), t, actual.get(key)));
        }
        actual.forEach((key, a) -> {
            if (!rows.containsKey(key)) {
                String[] ids = key.split(":");
                Partner p = pm.get(Long.valueOf(ids[0]));
                Item i = im.get(Long.valueOf(ids[1]));
                if (p != null && i != null && i.isActive()) {
                    rows.put(key, row(p, i, null, a));
                }
            }
        });
        return rows.values().stream().sorted(Comparator.comparing(TermRow::registered).thenComparing(r -> !r.slower())
                .thenComparing(TermRow::partnerCode).thenComparing(TermRow::itemCode)).toList();
    }

    /** 最近一年每个来源实际用了几天：采购按首次到货，生产按第一批入库。 */
    private Map<String, Actual> actuals() {
        LocalDateTime from = time.today().minusMonths(HISTORY_MONTHS).atStartOfDay();
        Map<String, List<Long>> days = new LinkedHashMap<>();
        List<Object[]> raw = new ArrayList<>(terms.purchaseLeads(from));
        raw.addAll(terms.productionLeads(from));
        for (Object[] r : raw) {
            LocalDate ordered = r[2] instanceof LocalDateTime t ? t.toLocalDate() : (LocalDate) r[2];
            days.computeIfAbsent(key((Long) r[0], (Long) r[1]), k -> new ArrayList<>())
                    .add(Math.max(0, ChronoUnit.DAYS.between(ordered, ((LocalDateTime) r[3]).toLocalDate())));
        }
        Map<String, Actual> out = new LinkedHashMap<>();
        days.forEach((k, v) -> out.put(k, new Actual(v.size(),
                BigDecimal.valueOf(v.stream().mapToLong(Long::longValue).sum()).divide(BigDecimal.valueOf(v.size()), 0, RoundingMode.UP).intValue(),
                v.stream().mapToInt(Long::intValue).max().orElse(0))));
        return out;
    }

    // ---------- 登记 ----------

    @LocksFirst
    @Transactional
    public TermRow save(Long partnerId, Long itemId, TermReq req) {
        SupplyTerm t = terms.lockBySource(partnerId, itemId).orElse(null);
        Partner p = lookup.partner(partnerId);
        Item i = lookup.item(itemId);
        String bad = notAllowed(p, i);
        if (bad != null) {
            throw new BizException(bad);
        }
        if (req.leadDays() == null && req.minOrderQty() == null && req.orderMultiple() == null) {
            throw new BizException("周期、起订量和订货倍数至少填一项；不需要这条登记了请删除");
        }
        Map<String, Object> before = fields(t);
        if (t == null) {
            t = blank(partnerId, itemId);
        }
        t.setLeadDays(req.leadDays());
        t.setMinOrderQty(req.minOrderQty());
        t.setOrderMultiple(req.orderMultiple());
        t.setNote(req.note() == null || req.note().isBlank() ? null : req.note().trim());
        String diff = FieldDiff.of(before, fields(t));
        if (!diff.isEmpty()) {
            stamp(t);
            terms.save(t);
            audit.log("登记采购周期和起订量", p.getCode() + "/" + i.getCode(), p.getName() + " · " + i.getName() + "：" + diff);
        }
        return row(p, i, t, null);
    }

    /** 询价定标后把报的交货天数记成采购周期，起订量和倍数不动。调用前已有事务。 */
    @Transactional
    public void recordLead(Long partnerId, Long itemId, int leadDays, String source) {
        SupplyTerm t = terms.lockBySource(partnerId, itemId).orElseGet(() -> blank(partnerId, itemId));
        Map<String, Object> before = fields(t);
        t.setLeadDays(Math.min(leadDays, 730));
        String diff = FieldDiff.of(before, fields(t));
        if (!diff.isEmpty()) {
            stamp(t);
            terms.save(t);
            Partner p = lookup.partner(partnerId);
            Item i = lookup.item(itemId);
            audit.log("登记采购周期和起订量", p.getCode() + "/" + i.getCode(), p.getName() + " · " + i.getName() + "：" + diff, source);
        }
    }

    @LocksFirst
    @Transactional
    public void remove(Long partnerId, Long itemId) {
        SupplyTerm t = terms.lockBySource(partnerId, itemId).orElseThrow(() -> BizException.notFound("采购周期登记"));
        Partner p = lookup.partner(partnerId);
        Item i = lookup.item(itemId);
        if (p.getKind() == PartnerKind.SUPPLIER && productionOnly()) {
            throw new BizException(NOT_YOURS);
        }
        terms.delete(t);
        audit.log("删除采购周期和起订量", p.getCode() + "/" + i.getCode(), p.getName() + " · " + i.getName() + "：" + FieldDiff.of(fields(t), fields(null)));
    }

    // 不标 @LocksFirst：先按编码只查 id，锁到以后才读登记
    /** 已有的来源，留空的格保留原值。有一行不对就整份不写。 */
    @Transactional
    public ImportResult importRows(ImportReq req) {
        Map<String, List<Long>> partnerIds = new HashMap<>();
        Map<String, List<Long>> itemIds = new HashMap<>();
        TreeSet<String> pc = codes(req.rows().stream().map(r -> r == null ? null : r.partnerCode()).toList());
        TreeSet<String> ic = codes(req.rows().stream().map(r -> r == null ? null : r.itemCode()).toList());
        if (!pc.isEmpty()) {
            partners.findCodeIds(pc).forEach(x -> partnerIds.computeIfAbsent(norm(x.getCode()), k -> new ArrayList<>()).add(x.getId()));
        }
        if (!ic.isEmpty()) {
            items.findCodeIds(ic).forEach(x -> itemIds.computeIfAbsent(norm(x.getCode()), k -> new ArrayList<>()).add(x.getId()));
        }
        List<Long> pids = partnerIds.values().stream().flatMap(List::stream).toList();
        Map<String, SupplyTerm> existing = pids.isEmpty() ? Map.of() : terms.lockByPartnerIds(pids).stream()
                .collect(Collectors.toMap(t -> key(t.getPartnerId(), t.getItemId()), t -> t));
        Map<Long, Partner> pm = partners.findAllById(pids).stream().collect(Collectors.toMap(Partner::getId, p -> p));
        Map<Long, Item> im = items.findAllById(itemIds.values().stream().flatMap(List::stream).toList()).stream().collect(Collectors.toMap(Item::getId, i -> i));

        List<RowError> errors = new ArrayList<>();
        List<SupplyTerm> toSave = new ArrayList<>();
        List<String> changes = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        int created = 0;
        int updated = 0;
        for (int n = 0; n < req.rows().size(); n++) {
            int line = n + 2;
            RowReq r = req.rows().get(n);
            if (r == null || r.partnerCode() == null || r.partnerCode().isBlank() || r.itemCode() == null || r.itemCode().isBlank()) {
                errors.add(new RowError(line, null, "请填写单位编码和物料编码"));
                continue;
            }
            String code = r.partnerCode().trim() + " / " + r.itemCode().trim();
            Long pid = one(partnerIds, r.partnerCode(), "单位编码", line, code, errors);
            Long iid = one(itemIds, r.itemCode(), "物料编码", line, code, errors);
            int before = errors.size();
            validator.validate(new TermReq(r.leadDays(), r.minOrderQty(), r.orderMultiple(), r.note()))
                    .forEach(v -> errors.add(new RowError(line, code, v.getMessage())));
            if (pid == null || iid == null || errors.size() > before) {
                continue;
            }
            String bad = notAllowed(pm.get(pid), im.get(iid));
            if (bad == null && !seen.add(key(pid, iid))) {
                bad = "和前面的行重复（同一单位和物料）";
            }
            SupplyTerm old = existing.get(key(pid, iid));
            if (bad == null && old == null && r.leadDays() == null && r.minOrderQty() == null && r.orderMultiple() == null) {
                bad = "周期、起订量和订货倍数至少填一项";
            }
            if (bad != null) {
                errors.add(new RowError(line, code, bad));
                continue;
            }
            SupplyTerm next = blank(pid, iid);
            next.setLeadDays(r.leadDays() != null || old == null ? r.leadDays() : old.getLeadDays());
            next.setMinOrderQty(r.minOrderQty() != null || old == null ? r.minOrderQty() : old.getMinOrderQty());
            next.setOrderMultiple(r.orderMultiple() != null || old == null ? r.orderMultiple() : old.getOrderMultiple());
            String note = r.note() == null || r.note().isBlank() ? null : r.note().trim();
            next.setNote(note != null || old == null ? note : old.getNote());
            String diff = FieldDiff.of(fields(old), fields(next));
            if (old == null) {
                created++;
            } else if (!diff.isEmpty()) {
                updated++;
            }
            if (!diff.isEmpty()) {
                changes.add(code + "：" + diff);
                if (!req.dryRun()) {
                    SupplyTerm t = old == null ? next : old;
                    // 先记着，全部校验通过再写；old 是已载入的实体，这里不能先改
                    next.setId(t.getId());
                    toSave.add(next);
                }
            }
        }
        boolean apply = errors.isEmpty() && !req.dryRun();
        if (apply) {
            toSave.forEach(this::stamp);
            terms.saveAll(toSave);
            // 审计内容最长 4000 字，分段写，每一处修改都留得下来
            StringBuilder sb = new StringBuilder();
            for (String c : changes) {
                if (sb.length() + c.length() > 3500) {
                    audit.log("导入采购周期和起订量", changes.size() + " 条", sb.toString());
                    sb.setLength(0);
                }
                sb.append(sb.isEmpty() ? "" : "\n").append(c);
            }
            if (!sb.isEmpty()) {
                audit.log("导入采购周期和起订量", changes.size() + " 条", sb.toString());
            }
        }
        return new ImportResult(req.rows().size(), created, updated, apply, errors);
    }

    // ---------- 公用 ----------

    /** 供应商登记原料、包材；生产方登记成品和半成品，生产部也能登记。不能登记时返回原因。 */
    private static String notAllowed(Partner p, Item i) {
        if (p.getKind() == PartnerKind.CUSTOMER) {
            return p.getName() + " 是客户，采购周期只登记供应商和生产方的";
        }
        boolean made = i.getItemType() == ItemType.FG || i.getItemType() == ItemType.SF;
        if (p.getKind() == PartnerKind.SUPPLIER && made) {
            return "供应商只登记原料和包材，" + i.getName() + " 是" + i.getItemType().getLabel();
        }
        if (p.getKind() != PartnerKind.SUPPLIER && !made) {
            return p.getName() + " 是" + p.getKind().getLabel() + "，只登记成品和半成品，" + i.getName() + " 是" + i.getItemType().getLabel();
        }
        return p.getKind() == PartnerKind.SUPPLIER && productionOnly() ? NOT_YOURS : null;
    }

    private static boolean productionOnly() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        java.util.Set<String> roles = auth == null ? java.util.Set.of()
                : auth.getAuthorities().stream().map(a -> a.getAuthority()).collect(Collectors.toSet());
        return roles.contains("ROLE_PRODUCTION") && !roles.contains("ROLE_ADMIN") && !roles.contains("ROLE_PURCHASE");
    }

    private void stamp(SupplyTerm t) {
        t.setUpdatedBy(currentUser.usernameOrSystem());
        t.setUpdatedAt(time.now());
    }

    private static SupplyTerm blank(Long partnerId, Long itemId) {
        SupplyTerm t = new SupplyTerm();
        t.setPartnerId(partnerId);
        t.setItemId(itemId);
        return t;
    }

    private static Map<String, Object> fields(SupplyTerm t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("周期（天）", t == null ? null : t.getLeadDays());
        m.put("起订量", t == null ? null : t.getMinOrderQty());
        m.put("订货倍数", t == null ? null : t.getOrderMultiple());
        m.put("备注", t == null ? null : t.getNote());
        return m;
    }

    private static TermRow row(Partner p, Item i, SupplyTerm t, Actual a) {
        Integer lead = t == null ? null : t.getLeadDays();
        return new TermRow(p.getId(), p.getCode(), p.getName(), p.getKind(), i.getId(), i.getCode(), i.getName(), i.getUnit(), t != null, lead,
                t == null ? null : t.getMinOrderQty(), t == null ? null : t.getOrderMultiple(), t == null ? null : t.getNote(),
                t == null ? null : t.getUpdatedBy(), t == null ? null : t.getUpdatedAt(),
                a == null ? 0 : a.count(), a == null ? null : a.avg(), a == null ? null : a.max(), a != null && lead != null && a.avg() > lead);
    }

    private static Long one(Map<String, List<Long>> ids, String code, String label, int line, String ref, List<RowError> errors) {
        List<Long> found = ids.getOrDefault(norm(code), List.of());
        if (found.size() == 1) {
            return found.get(0);
        }
        errors.add(new RowError(line, ref, label + " " + code.trim() + (found.isEmpty() ? " 不存在，请先在主数据登记" : " 对应多条主数据，请核对大小写")));
        return null;
    }

    private static TreeSet<String> codes(List<String> raw) {
        return raw.stream().filter(c -> c != null && !c.isBlank()).map(SupplyTermService::norm).collect(Collectors.toCollection(TreeSet::new));
    }

    private static String norm(String code) {
        return code.trim().toLowerCase(Locale.ROOT);
    }

    private static String key(Long partnerId, Long itemId) {
        return partnerId + ":" + itemId;
    }
}
