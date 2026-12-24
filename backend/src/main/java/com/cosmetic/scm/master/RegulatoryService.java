package com.cosmetic.scm.master;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.RawMaterialKind;
import com.cosmetic.scm.domain.RegulatedCatalog;
import com.cosmetic.scm.domain.rules.FormulaCompliance;
import com.cosmetic.scm.domain.rules.SameSubstanceLimit;
import com.cosmetic.scm.master.MasterImportService.RowError;
import com.cosmetic.scm.security.CurrentUser;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 原料法规目录：导入后，配方校验、下单和询价都按它判断，比物料上人工勾选的更严就按它。
 * 系统不内置法规数据，内容要按官方发布的版本导入，来源必填。
 * 按 INCI 名称、别名和 CAS 号对照，多个条目取最严的。
 */
@Service
@RequiredArgsConstructor
public class RegulatoryService {

    private final RegulatedSubstanceRepository substances;
    private final RegulatedAliasRepository aliasRepo;
    private final RegulatedCasRepository casRepo;
    private final ItemRepository items;
    private final BomRepository boms;
    private final BomLineRepository bomLines;
    private final RawMaterialCompositions compositions;
    private final Validator validator;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    private static final int AUDIT_PART_CHARS = 950;

    public record RowReq(@NotNull(message = "请填写类别") RegulatedCatalog catalog,
                         @NotBlank(message = "请填写 INCI 名称") @Size(max = 200) String inciName,
                         @Size(max = 200) String cnName, @Size(max = 40) String casNo,
                         @DecimalMin(value = "0", message = "上限不能为负") @DecimalMax(value = "100", message = "上限不能超过 100") @Digits(integer = 5, fraction = 4, message = "上限最多 4 位小数") BigDecimal maxPct,
                         @Size(max = 500) String conditions,
                         @NotBlank(message = "请填写来源文件和版本") @Size(max = 200) String source,
                         @Size(max = 1000, message = "别名太长，最多 1000 字") String aliases) {
        public RowReq(RegulatedCatalog catalog, String inciName, String cnName, String casNo, BigDecimal maxPct, String conditions, String source) {
            this(catalog, inciName, cnName, casNo, maxPct, conditions, source, null);
        }
    }

    public record Change(String code, String field, String from, String to) {
    }

    public record RegImportResult(int total, int created, int updated, boolean applied, List<RowError> errors, List<Change> changes) {
    }

    public record ImportReq(@NotEmpty(message = "没有可导入的行") @Size(max = 5000, message = "一次最多导入 5000 行，请分成几个文件") List<RowReq> rows, boolean dryRun) {
    }

    public record RetireReq(@NotBlank(message = "请写明停用原因") @Size(max = 300) String reason) {
    }

    public record SubstanceView(Long id, RegulatedCatalog catalog, String catalogLabel, String inciName, String cnName, String casNo, BigDecimal maxPct,
                                String conditions, String source, boolean active, String updatedBy, LocalDateTime updatedAt, String aliases) {
    }

    /** state：BANNED_NOT_MARKED 目录禁用，物料没标；LIMIT_LOOSER 物料的上限比目录松或没填；NO_INCI 没填 INCI，对不上。 */
    public record ItemGap(Long itemId, String code, String name, String inci, String state, String detail) {
    }

    /** 生效配方里，按当前目录已经不合规的物料。 */
    public record Violation(Long fgItemId, String fgCode, String fgName, String itemCode, String message) {

        /** 不能看配方的岗位只知道哪个成品有问题，不给物料和浓度。 */
        Violation withoutFormula() {
            return new Violation(fgItemId, fgCode, fgName, null, "有物料不符合法规目录");
        }
    }

    public record Comparison(long activeRules, List<ItemGap> gaps, List<Violation> violations) {
    }

    /**
     * 和物料对照用的键：不分大小写、不分重音、去首尾空格。
     * MySQL 的 utf8mb4_0900_ai_ci 认为 é 和 e 相同，这里不折叠的话，Café 和 Cafe 在文件里不算重复，到库里却是同一行，
     * 禁用条目会被悄悄改掉。H2 区分重音，测不出来。
     */
    public static String key(String inci) {
        if (inci == null) {
            return "";
        }
        return Normalizer.normalize(inci.trim(), Normalizer.Form.NFKD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).trim();
    }

    /** 禁用最严；限用里上限越小越严；限用没上限的最松。 */
    static Optional<RegulatedSubstance> strictest(java.util.Collection<RegulatedSubstance> list) {
        return list.stream().min(java.util.Comparator.<RegulatedSubstance>comparingInt(s -> s.getCatalog() == RegulatedCatalog.BANNED ? 0 : s.getMaxPct() != null ? 1 : 2)
                .thenComparing(s -> s.getMaxPct() == null ? BigDecimal.valueOf(Long.MAX_VALUE) : s.getMaxPct()));
    }

    /** 物料上标了禁用、目录里是禁用，或签批过的组成里有禁用组分。 */
    public boolean isBanned(Item item) {
        return materialRules(List.of(item)).get(item.getId()).banned();
    }

    /** 物料上的上限和目录的上限取严的。 */
    private static BigDecimal effectiveLimit(BigDecimal mine, BigDecimal rule) {
        if (mine == null) {
            return rule;
        }
        return rule == null || mine.compareTo(rule) <= 0 ? mine : rule;
    }

    private record Catalog(Map<String, List<RegulatedSubstance>> byName, Map<String, List<RegulatedSubstance>> byCas) {

        /** 保留所有命中的条目，较宽松的条目也能把不同名称连起来。 */
        List<RegulatedSubstance> find(String inciKey, String cas) {
            List<RegulatedSubstance> found = new ArrayList<>(byName.getOrDefault(inciKey, List.of()));
            if (cas != null) found.addAll(byCas.getOrDefault(cas, List.of()));
            return found;
        }
    }

    private Catalog catalog(Set<String> names, Set<String> numbers) {
        Map<String, List<RegulatedSubstance>> byName = new HashMap<>();
        List<RegulatedAlias> aliases = names.isEmpty() ? List.of() : aliasRepo.findByAliasKeyIn(names);
        List<RegulatedCas> casRows = numbers.isEmpty() ? List.of() : casRepo.findByCasIn(numbers);
        Set<Long> ids = new HashSet<>();
        aliases.forEach(a -> ids.add(a.getSubstanceId()));
        casRows.forEach(c -> ids.add(c.getSubstanceId()));
        Map<Long, RegulatedSubstance> active = new HashMap<>();
        if (!ids.isEmpty()) {
            substances.findAllById(ids).stream().filter(RegulatedSubstance::isActive).forEach(s -> active.put(s.getId(), s));
        }
        if (!names.isEmpty()) {
            substances.findByInciKeyIn(names).stream().filter(RegulatedSubstance::isActive)
                    .forEach(s -> byName.computeIfAbsent(s.getInciKey(), k -> new ArrayList<>()).add(s));
        }
        for (RegulatedAlias a : aliases) {
            RegulatedSubstance s = active.get(a.getSubstanceId());
            if (s != null) byName.computeIfAbsent(a.getAliasKey(), k -> new ArrayList<>()).add(s);
        }
        Map<String, List<RegulatedSubstance>> byCas = new HashMap<>();
        for (RegulatedCas c : casRows) {
            RegulatedSubstance s = active.get(c.getSubstanceId());
            if (s != null) byCas.computeIfAbsent(c.getCas(), k -> new ArrayList<>()).add(s);
        }
        return new Catalog(byName, byCas);
    }

    /**
     * 物料里的一种物质。component 为空表示物料本身，按全量算；否则是签批过的组成里的组分，sharePct 是它在原料里的含量 %。
     */
    public record Part(String component, Set<String> keys, BigDecimal sharePct, BigDecimal limitPct) {
    }

    /**
     * limitPct：对整个物料用量的上限；parts：参与同一物质合计的各部分，禁用的没有（已逐行拦截）；
     * bannedComponent：组成里的禁用组分；itemized：物料自己的 INCI、CAS 号对应的物质已经在组成里按含量列出，不再按全量算。
     */
    public record MaterialRule(boolean banned, String bannedComponent, BigDecimal limitPct, List<Part> parts, boolean itemized) {
    }

    /** 一批物料的规则一次查完，目录和组成都只查一次。 */
    public Map<Long, MaterialRule> materialRules(Collection<Item> materials) {
        List<Item> raw = materials.stream().filter(m -> m.getItemType() == ItemType.RM).toList();
        Map<Long, List<RawMaterialCompositions.Composition>> formulas = compositions.approved(raw.stream().map(Item::getId).toList());
        Set<String> names = new HashSet<>();
        Set<String> numbers = new HashSet<>();
        for (Item m : raw) {
            collect(names, numbers, key(m.getInci()), m.getCasNo());
        }
        formulas.values().forEach(l -> l.forEach(f -> f.components().forEach(c -> collect(names, numbers, c.getInciKey(), c.getCasNo()))));
        Catalog catalog = catalog(names, numbers);
        Map<Long, MaterialRule> rules = new HashMap<>();
        for (Item m : materials) {
            rules.put(m.getId(), m.getItemType() == ItemType.RM ? ruleFor(m, formulas.getOrDefault(m.getId(), List.of()), catalog)
                    : new MaterialRule(m.isBanned(), null, m.getLimitPct(), List.of(), false));
        }
        return rules;
    }

    private static void collect(Set<String> names, Set<String> numbers, String inciKey, String cas) {
        if (!inciKey.isEmpty()) names.add(inciKey);
        if (cas != null && !cas.isBlank()) numbers.add(cas);
    }

    /** 名称或 CAS 号对上的一种物质。profile 是第几份组成，物料本身为 -1。 */
    private record Piece(int profile, String component, Set<String> keys, BigDecimal share, BigDecimal limit) {
    }

    private static MaterialRule ruleFor(Item m, List<RawMaterialCompositions.Composition> formulas, Catalog catalog) {
        List<RegulatedSubstance> own = catalog.find(key(m.getInci()), m.getCasNo());
        Set<String> ownKeys = keysOf(key(m.getInci()), m.getCasNo(), own);
        boolean banned = m.isBanned() || banned(own);
        String bannedComponent = null;
        // 每一份组成都把物料自己的物质列出来了，才能不按全量算；有一份没列（比如另一家供的是单一成分）就还按全量
        boolean itemized = !formulas.isEmpty() && !ownKeys.isEmpty();
        List<Piece> pieces = new ArrayList<>();
        for (int i = 0; i < formulas.size(); i++) {
            boolean listed = false;
            for (RawMaterialComponent c : formulas.get(i).components()) {
                List<RegulatedSubstance> found = catalog.find(c.getInciKey(), c.getCasNo());
                Set<String> keys = keysOf(c.getInciKey(), c.getCasNo(), found);
                if (bannedComponent == null && banned(found)) {
                    bannedComponent = c.getCnName();
                }
                listed |= !Collections.disjoint(keys, ownKeys);
                pieces.add(new Piece(i, c.getCnName(), keys, c.limitShare(), strictest(found).map(RegulatedSubstance::getMaxPct).orElse(null)));
            }
            itemized &= listed && formulas.get(i).profile().getKind() == RawMaterialKind.COMPOUND;
        }
        BigDecimal limit = itemized ? m.getLimitPct() : effectiveLimit(m.getLimitPct(), strictest(own).map(RegulatedSubstance::getMaxPct).orElse(null));
        if (banned || bannedComponent != null) {
            return new MaterialRule(true, bannedComponent, limit, List.of(), itemized);
        }
        if (!itemized && !ownKeys.isEmpty()) {
            pieces.add(0, new Piece(-1, null, ownKeys, null, limit));
        }
        return new MaterialRule(false, null, limit, merge(pieces), itemized);
    }

    /** 同一物质：同一份组成里的加起来，几家生产商的取含量最高的；和物料本身是同一物质的按全量，不重复算。 */
    private static List<Part> merge(List<Piece> pieces) {
        List<List<Piece>> groups = new ArrayList<>();
        for (Piece p : pieces) {
            List<Piece> joined = new ArrayList<>();
            for (var it = groups.iterator(); it.hasNext(); ) {
                List<Piece> g = it.next();
                if (g.stream().anyMatch(x -> !Collections.disjoint(x.keys(), p.keys()))) {
                    joined.addAll(g);
                    it.remove();
                }
            }
            joined.add(p);
            groups.add(joined);
        }
        List<Part> parts = new ArrayList<>();
        for (List<Piece> g : groups) {
            Set<String> keys = new HashSet<>();
            g.forEach(p -> keys.addAll(p.keys()));
            BigDecimal limit = g.stream().map(Piece::limit).filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
            if (g.stream().anyMatch(p -> p.component() == null)) {
                parts.add(new Part(null, keys, null, limit));
                continue;
            }
            Map<Integer, BigDecimal> shares = new HashMap<>();
            g.forEach(p -> shares.merge(p.profile(), p.share(), BigDecimal::add));
            parts.add(new Part(g.get(0).component(), keys, shares.values().stream().max(Comparator.naturalOrder()).orElseThrow(), limit));
        }
        return parts;
    }

    private static boolean banned(List<RegulatedSubstance> found) {
        return found.stream().anyMatch(s -> s.getCatalog() == RegulatedCatalog.BANNED);
    }

    private static Set<String> keysOf(String inciKey, String cas, List<RegulatedSubstance> found) {
        Set<String> keys = new HashSet<>();
        if (!inciKey.isEmpty()) keys.add("inci:" + inciKey);
        if (cas != null && !cas.isBlank()) keys.add("cas:" + cas);
        found.forEach(s -> keys.add("id:" + s.getId()));
        return keys;
    }

    public record MaterialLine(Item item, BigDecimal qtyPer, MaterialRule rule) {
        FormulaCompliance.Check check(Item fg) {
            String name = rule.bannedComponent() == null ? item.getName() : item.getName() + "（含禁用的" + rule.bannedComponent() + "）";
            return FormulaCompliance.check(name, item.getItemType() == ItemType.RM, rule.banned(),
                    rule.limitPct(), qtyPer, item.getUnit(), fg.getNetG());
        }
    }

    /** 复配组分超限，或同一物质分在几个原料里合计超限的组。下标对应传入的行。 */
    public static List<SameSubstanceLimit.Excess> excesses(Item fg, List<MaterialLine> lines) {
        List<SameSubstanceLimit.Line> parts = new ArrayList<>();
        List<Integer> rows = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            MaterialLine l = lines.get(i);
            for (Part p : l.rule().parts()) {
                parts.add(new SameSubstanceLimit.Line(l.item().getName(), p.keys(), p.limitPct(), l.qtyPer(), l.item().getUnit(), p.component(), p.sharePct()));
                rows.add(i);
            }
        }
        return SameSubstanceLimit.check(parts, fg.getNetG()).stream()
                .map(e -> new SameSubstanceLimit.Excess(e.indices().stream().map(rows::get).distinct().toList(), e.totalPct(), e.limitPct(), e.message())).toList();
    }

    @Transactional(readOnly = true)
    public List<SubstanceView> list() {
        return substances.findAllByOrderByCatalogAscInciNameAsc().stream().map(RegulatoryService::view).toList();
    }

    /** 全成或全不成。已存在的 INCI 按修改处理，审计记下改了什么。 */
    /** 先校验、算出变化，全部通过才写。一行一查会让大目录慢到超时：实测 5000 行 49 秒，预检也一样。 */
    @Transactional
    public RegImportResult importRows(ImportReq req) {
        List<RowError> errors = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int created = 0;
        int updated = 0;
        List<Change> changes = new ArrayList<>();
        Set<String> sources = new java.util.LinkedHashSet<>();
        Map<String, RegulatedSubstance> existing = substances.findByInciKeyIn(req.rows().stream().map(r -> key(r.inciName())).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(RegulatedSubstance::getInciKey, s -> s));
        // 别名不能和别的条目的名称或别名重复：文件里的名称和别名、库里的名称和别名都要查，一次查完
        Map<String, String> fileOwner = new HashMap<>();
        for (RowReq r : req.rows()) {
            if (r.inciName() != null && !r.inciName().isBlank()) {
                fileOwner.putIfAbsent(key(r.inciName()), key(r.inciName()));
            }
        }
        Set<String> allAliasKeys = req.rows().stream().flatMap(r -> parseAliases(r.aliases()).stream()).map(RegulatoryService::key).collect(Collectors.toSet());
        Map<String, String> dbNameOwner = allAliasKeys.isEmpty() ? Map.of() : substances.findByInciKeyIn(allAliasKeys).stream()
                .collect(Collectors.toMap(RegulatedSubstance::getInciKey, RegulatedSubstance::getInciKey));
        Set<String> nameAndAliasKeys = new HashSet<>(allAliasKeys);
        nameAndAliasKeys.addAll(fileOwner.keySet());
        Map<String, Long> dbAliasOwner = nameAndAliasKeys.isEmpty() ? Map.of() : aliasRepo.findByAliasKeyIn(nameAndAliasKeys).stream()
                .collect(Collectors.toMap(RegulatedAlias::getAliasKey, RegulatedAlias::getSubstanceId));
        Map<Long, String> idToKey = new HashMap<>();
        if (!dbAliasOwner.isEmpty()) {
            substances.findAllById(new HashSet<>(dbAliasOwner.values())).forEach(s -> idToKey.put(s.getId(), s.getInciKey()));
        }
        for (int i = 0; i < req.rows().size(); i++) {
            RowReq r = req.rows().get(i);
            int line = i + 2;
            String inci = r.inciName() == null ? null : r.inciName().trim();
            Set<ConstraintViolation<RowReq>> bad = validator.validate(r);
            if (!bad.isEmpty()) {
                errors.add(new RowError(line, inci, bad.stream().map(ConstraintViolation::getMessage).sorted().collect(Collectors.joining("；"))));
                continue;
            }
            if (!seen.add(key(inci))) {
                errors.add(new RowError(line, inci, "INCI 在文件里重复"));
                continue;
            }
            if (r.catalog() == RegulatedCatalog.BANNED && r.maxPct() != null) {
                errors.add(new RowError(line, inci, "禁用的不能填浓度上限"));
                continue;
            }
            String mine = key(inci);
            String other = dbAliasOwner.containsKey(mine) && !mine.equals(idToKey.get(dbAliasOwner.get(mine))) ? idToKey.get(dbAliasOwner.get(mine)) : null;
            if (other != null && !fileRedefinesAliases(req, other)) {
                errors.add(new RowError(line, inci, "INCI 已是目录里另一条的别名，请先从那一条去掉"));
                continue;
            }
            String conflict = null;
            for (String alias : parseAliases(r.aliases())) {
                String ak = key(alias);
                if (ak.length() > 200) {
                    conflict = "别名“" + alias + "”太长，每个最多 200 字";
                } else if (ak.equals(mine)) {
                    conflict = "别名“" + alias + "”和名称相同";
                } else if (fileOwner.containsKey(ak) && !fileOwner.get(ak).equals(mine)) {
                    conflict = "别名“" + alias + "”在文件里已是另一条的名称或别名";
                } else if (dbNameOwner.containsKey(ak)) {
                    conflict = "别名“" + alias + "”已是目录里另一条的名称";
                } else if (dbAliasOwner.containsKey(ak) && !mine.equals(idToKey.get(dbAliasOwner.get(ak))) && !fileRedefinesAliases(req, idToKey.get(dbAliasOwner.get(ak)))) {
                    conflict = "别名“" + alias + "”已是目录里另一条的别名";
                }
                if (conflict != null) {
                    break;
                }
                fileOwner.put(ak, mine);
            }
            if (conflict != null) {
                errors.add(new RowError(line, inci, conflict));
                continue;
            }
            RegulatedSubstance old = existing.get(key(inci));
            if (old == null) {
                created++;
            } else {
                updated++;
                changes.addAll(changesOf(old, inci, r));
            }
            sources.add(r.source().trim());
        }
        boolean apply = errors.isEmpty() && !req.dryRun();
        if (apply) {
            // 操作人只查一次：每查一次库 Hibernate 都要检查一遍所有已载入的条目，逐行查就是平方级
            String by = currentUser.usernameOrSystem();
            LocalDateTime now = time.now();
            // 文件里出现的已有条目，别名按文件重写：整批删一次
            List<Long> rewrite = existing.values().stream().map(RegulatedSubstance::getId).toList();
            if (!rewrite.isEmpty()) {
                aliasRepo.deleteBySubstanceIds(rewrite);
                casRepo.deleteBySubstanceIds(rewrite);
            }
            for (RowReq r : req.rows()) {
                RegulatedSubstance s = write(existing.getOrDefault(key(r.inciName()), new RegulatedSubstance()), r, by, now);
                for (String alias : parseAliases(r.aliases())) {
                    RegulatedAlias a = new RegulatedAlias();
                    a.setSubstanceId(s.getId());
                    a.setAliasKey(key(alias));
                    aliasRepo.save(a);
                }
                // CAS 列里能识别的号才用于对照，“无”之类的只保留文字
                for (String cas : com.cosmetic.scm.domain.rules.CasNumber.parseAll(r.casNo())) {
                    RegulatedCas c = new RegulatedCas();
                    c.setSubstanceId(s.getId());
                    c.setCas(cas);
                    casRepo.save(c);
                }
            }
            audit.log("导入法规目录", req.rows().size() + " 条", "新增 " + created + "，修改 " + updated + "，规则变化 " + changes.size() + " 处；来源 " + String.join("、", sources));
            logChanges(changes);
        }
        return new RegImportResult(req.rows().size(), created, updated, apply, errors, changes);
    }

    /**
     * 审计详情最长 1000 字，合在一条里会被截断，查不出改了什么，所以分段写。
     * 也不能一条变化写一行：写审计要查操作人，5000 条全变时要 65 秒，超过 nginx 的 60 秒，用户看到 504 而事务还在跑。
     */
    private void logChanges(List<Change> changes) {
        StringBuilder part = new StringBuilder();
        for (Change c : changes) {
            String one = c.code() + "：" + c.field() + " " + c.from() + " 改为 " + c.to();
            if (part.length() + one.length() + 1 > AUDIT_PART_CHARS) {
                audit.log("修改法规条目", "法规目录", part.toString());
                part.setLength(0);
            }
            part.append(part.isEmpty() ? "" : "；").append(one);
        }
        if (!part.isEmpty()) {
            audit.log("修改法规条目", "法规目录", part.toString());
        }
    }

    /** 只列影响校验的变化。来源每个版本都不同，列出来反而看不到真正的变化。 */
    private List<Change> changesOf(RegulatedSubstance old, String inci, RowReq r) {
        List<Change> list = new ArrayList<>();
        if (old.getCatalog() != r.catalog()) {
            list.add(new Change(inci, "类别", old.getCatalog().getLabel(), r.catalog().getLabel()));
        }
        if (!sameNumber(old.getMaxPct(), r.maxPct())) {
            list.add(new Change(inci, "浓度上限", pctOrNone(old.getMaxPct()), pctOrNone(r.maxPct())));
        }
        if (!old.isActive()) {
            list.add(new Change(inci, "状态", "已停用", "生效"));
        }
        String casBefore = String.join("; ", com.cosmetic.scm.domain.rules.CasNumber.parseAll(old.getCasNo()));
        String casAfter = String.join("; ", com.cosmetic.scm.domain.rules.CasNumber.parseAll(r.casNo()));
        if (!casBefore.equals(casAfter)) {
            list.add(new Change(inci, "CAS 号", casBefore.isEmpty() ? "无" : casBefore, casAfter.isEmpty() ? "无" : casAfter));
        }
        String before = aliasText(parseAliases(old.getAliases()));
        String after = aliasText(parseAliases(r.aliases()));
        if (!before.equals(after)) {
            list.add(new Change(inci, "别名", before.isEmpty() ? "无" : before, after.isEmpty() ? "无" : after));
        }
        return list;
    }

    /** 分号（中英文）分隔，去空、按对照键去重。 */
    static List<String> parseAliases(String s) {
        if (s == null || s.isBlank()) {
            return List.of();
        }
        Map<String, String> byKey = new java.util.LinkedHashMap<>();
        for (String part : s.split("[;；]")) {
            String t = part.trim();
            if (!t.isEmpty()) {
                byKey.putIfAbsent(key(t), t);
            }
        }
        return new ArrayList<>(byKey.values());
    }

    private static String aliasText(List<String> aliases) {
        return aliases.stream().sorted(java.util.Comparator.comparing(RegulatoryService::key)).collect(Collectors.joining("; "));
    }

    /** 那一条也在这次文件里：它的别名会按文件重写，库里的旧别名不算冲突。 */
    private static boolean fileRedefinesAliases(ImportReq req, String otherKey) {
        return otherKey != null && req.rows().stream().anyMatch(r -> r.inciName() != null && key(r.inciName()).equals(otherKey)
                && parseAliases(r.aliases()).stream().noneMatch(a -> key(a).equals(otherKey)));
    }

    private RegulatedSubstance write(RegulatedSubstance s, RowReq r, String by, LocalDateTime now) {
        String inci = r.inciName().trim();
        s.setCatalog(r.catalog());
        s.setInciName(inci);
        s.setInciKey(key(inci));
        s.setCnName(blankToNull(r.cnName()));
        s.setCasNo(blankToNull(r.casNo()));
        s.setMaxPct(r.maxPct());
        s.setConditions(blankToNull(r.conditions()));
        s.setSource(r.source().trim());
        s.setActive(true);
        s.setUpdatedBy(by);
        s.setUpdatedAt(now);
        List<String> al = parseAliases(r.aliases());
        s.setAliases(al.isEmpty() ? null : String.join("; ", al));
        return substances.save(s);
    }

    /** 法规目录只增不删，不再适用的停用，留下记录。 */
    @Transactional
    public SubstanceView retire(Long id, RetireReq req) {
        RegulatedSubstance s = substances.findById(id).orElseThrow(() -> BizException.notFound("目录条目"));
        if (!s.isActive()) {
            throw new BizException(s.getInciName() + " 已经停用");
        }
        s.setActive(false);
        s.setUpdatedBy(currentUser.usernameOrSystem());
        s.setUpdatedAt(time.now());
        substances.save(s);
        audit.log("停用法规目录条目", s.getInciName(), s.getCatalog().getLabel() + plainPct(s.getMaxPct()), req.reason().trim());
        return view(s);
    }

    @Transactional(readOnly = true)
    public Comparison compare() {
        Map<String, RegulatedSubstance> rules = substances.findByActiveTrue().stream().collect(Collectors.toMap(RegulatedSubstance::getInciKey, s -> s));
        long ruleCount = rules.size();
        Map<Long, RegulatedSubstance> byId = rules.values().stream().collect(Collectors.toMap(RegulatedSubstance::getId, x -> x));
        // 别名和 CAS 号也能对上：这两张表只有目录这么大，整张读出来
        Map<String, List<RegulatedSubstance>> byName = new HashMap<>();
        rules.forEach((k, v) -> byName.computeIfAbsent(k, x -> new ArrayList<>()).add(v));
        for (RegulatedAlias a : aliasRepo.findAll()) {
            RegulatedSubstance x = byId.get(a.getSubstanceId());
            if (x != null) {
                byName.computeIfAbsent(a.getAliasKey(), k -> new ArrayList<>()).add(x);
            }
        }
        Map<String, List<RegulatedSubstance>> byCas = new HashMap<>();
        for (RegulatedCas c : casRepo.findAll()) {
            RegulatedSubstance x = byId.get(c.getSubstanceId());
            if (x != null) {
                byCas.computeIfAbsent(c.getCas(), k -> new ArrayList<>()).add(x);
            }
        }
        List<ItemGap> gaps = new ArrayList<>();
        List<Item> raw = items.findByItemTypeOrderByCode(ItemType.RM).stream().filter(Item::isActive).toList();
        Map<Long, MaterialRule> composed = materialRules(raw);
        for (Item i : raw) {
            MaterialRule mine = composed.get(i.getId());
            boolean noInci = i.getInci() == null || i.getInci().isBlank();
            boolean noCas = i.getCasNo() == null || i.getCasNo().isBlank();
            if (noInci && noCas) {
                // 登记过组分的，按组分对照
                if (!mine.parts().isEmpty() || mine.bannedComponent() != null) {
                    continue;
                }
                gaps.add(new ItemGap(i.getId(), i.getCode(), i.getName(), null, "NO_INCI", "INCI 和 CAS 号都没填，法规目录对不上，不会被校验"));
                continue;
            }
            List<RegulatedSubstance> found = new ArrayList<>();
            if (!noInci) {
                found.addAll(byName.getOrDefault(key(i.getInci()), List.of()));
            }
            if (!noCas) {
                found.addAll(byCas.getOrDefault(i.getCasNo(), List.of()));
            }
            RegulatedSubstance s = strictest(found).orElse(null);
            if (s == null) {
                continue;
            }
            if (s.getCatalog() == RegulatedCatalog.BANNED && !i.isBanned()) {
                gaps.add(new ItemGap(i.getId(), i.getCode(), i.getName(), i.getInci(), "BANNED_NOT_MARKED", "目录里是禁用（" + s.getInciName() + "），物料上没标。系统已按禁用处理，请把物料也改过来"));
            } else if (!mine.itemized() && s.getMaxPct() != null && (i.getLimitPct() == null || i.getLimitPct().compareTo(s.getMaxPct()) > 0)) {
                gaps.add(new ItemGap(i.getId(), i.getCode(), i.getName(), i.getInci(), "LIMIT_LOOSER",
                        "目录上限 " + plain(s.getMaxPct()) + "%（" + s.getInciName() + "），物料上是 " + (i.getLimitPct() == null ? "没填" : plain(i.getLimitPct()) + "%") + "。系统已按目录校验"));
            }
        }
        return new Comparison(ruleCount, gaps, violations());
    }

    /**
     * 按当前目录，生效配方里已经不合规的物料。法规一变，已上市的产品就可能不合规，要有人看到。
     * 只展开含目录原料或自有限量原料的配方。
     */
    @Transactional(readOnly = true)
    public List<Violation> violations() {
        List<Violation> out = new ArrayList<>();
        List<Object[]> matched = new ArrayList<>(bomLines.findLinesOfRegulatedItems());
        matched.addAll(bomLines.findLinesMatchedByAlias());
        matched.addAll(bomLines.findLinesMatchedByCas());
        Set<Long> bomIds = new HashSet<>(bomLines.findBomIdsWithLimitedRawMaterials());
        for (Object[] row : matched) {
            if (((Item) row[1]).getItemType() == ItemType.RM) bomIds.add(((BomLine) row[0]).getBomId());
        }
        bomIds.addAll(bomLines.findBomIdsWithRegulatedComponents());
        // 逐行结果仍按原查询返回，只有合计需要展开候选配方的全部行。
        Set<Long> allIds = new HashSet<>(bomIds);
        matched.forEach(row -> allIds.add(((BomLine) row[0]).getBomId()));
        if (allIds.isEmpty()) return out;
        Map<Long, Bom> byId = boms.findAllById(allIds).stream().collect(Collectors.toMap(Bom::getId, b -> b));
        List<BomLine> lines = bomIds.isEmpty() ? List.of() : bomLines.findByBomIdInOrderByBomIdAscLineNoAsc(bomIds);
        Set<Long> itemIds = lines.stream().map(BomLine::getItemId).collect(Collectors.toSet());
        byId.values().forEach(b -> itemIds.add(b.getFgItemId()));
        if (itemIds.isEmpty()) return out;
        Map<Long, Item> im = items.findAllById(itemIds).stream().collect(Collectors.toMap(Item::getId, i -> i));
        // 目录和组成只批量查一次，合计则按配方隔开，保留行号顺序。
        var rules = materialRules(im.values());
        // 同一配方行可能按名称、别名、CAS 号各对上一次，只报一次
        Set<String> reported = new HashSet<>();
        for (Object[] row : matched) {
            BomLine line = (BomLine) row[0];
            Item m = (Item) row[1];
            RegulatedSubstance s = (RegulatedSubstance) row[2];
            Bom bom = byId.get(line.getBomId());
            Item fg = bom == null ? null : im.get(bom.getFgItemId());
            if (fg == null || !fg.isActive()) {
                continue;
            }
            // 这种物质已经在组成里按含量列出，超不超限看下面的合计
            if (s.getCatalog() != RegulatedCatalog.BANNED && rules.containsKey(m.getId()) && rules.get(m.getId()).itemized()) {
                continue;
            }
            FormulaCompliance.Check c = FormulaCompliance.check(m.getName(), true, s.getCatalog() == RegulatedCatalog.BANNED, s.getMaxPct(), line.getQtyPer(), m.getUnit(), fg.getNetG());
            if (c.blocking() && reported.add(fg.getId() + "/" + m.getId())) {
                out.add(new Violation(fg.getId(), fg.getCode(), fg.getName(), m.getCode(), c.message()));
            }
        }
        Map<Long, List<MaterialLine>> grouped = new LinkedHashMap<>();
        for (BomLine line : lines) {
            Item m = im.get(line.getItemId());
            if (m != null) {
                grouped.computeIfAbsent(line.getBomId(), k -> new ArrayList<>())
                        .add(new MaterialLine(m, line.getQtyPer(), rules.get(m.getId())));
            }
        }
        grouped.forEach((id, formula) -> {
            Bom bom = byId.get(id);
            Item fg = bom == null ? null : im.get(bom.getFgItemId());
            if (fg == null || !fg.isActive()) return;
            for (MaterialLine line : formula) {
                if (line.rule().bannedComponent() != null && reported.add(fg.getId() + "/" + line.item().getId())) {
                    out.add(new Violation(fg.getId(), fg.getCode(), fg.getName(), line.item().getCode(), line.check(fg).message()));
                }
            }
            for (var excess : excesses(fg, formula)) {
                String codes = excess.indices().stream().map(i -> formula.get(i).item().getCode()).collect(Collectors.joining("、"));
                out.add(new Violation(fg.getId(), fg.getCode(), fg.getName(), codes, excess.message()));
            }
        });
        return out;
    }

    private static SubstanceView view(RegulatedSubstance s) {
        return new SubstanceView(s.getId(), s.getCatalog(), s.getCatalog().getLabel(), s.getInciName(), s.getCnName(), s.getCasNo(), s.getMaxPct(), s.getConditions(),
                s.getSource(), s.isActive(), s.getUpdatedBy(), s.getUpdatedAt(), s.getAliases());
    }

    private static boolean sameNumber(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String plainPct(BigDecimal v) {
        return v == null ? "" : " " + plain(v) + "%";
    }

    private static String pctOrNone(BigDecimal v) {
        return v == null ? "无上限" : plain(v) + "%";
    }
}
