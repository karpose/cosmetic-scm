package com.cosmetic.scm.plm;

import static com.cosmetic.scm.master.RegulatoryService.key;
import static com.cosmetic.scm.plm.RawMaterialService.blankToNull;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.RawMaterialKind;
import com.cosmetic.scm.domain.RawMaterialStatus;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterImportService.ImportResult;
import com.cosmetic.scm.master.MasterImportService.RowError;
import com.cosmetic.scm.master.RawMaterialComponent;
import com.cosmetic.scm.master.RawMaterialComponentRepository;
import com.cosmetic.scm.master.RawMaterialProfile;
import com.cosmetic.scm.master.RawMaterialProfileRepository;
import com.cosmetic.scm.plm.RawMaterialService.ComponentReq;
import com.cosmetic.scm.plm.RawMaterialService.RegisterReq;
import com.cosmetic.scm.plm.RawMaterialService.Source;
import com.cosmetic.scm.security.CurrentUser;

import jakarta.validation.Validator;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 每行一个组分，同来源的行按文件顺序合成一份待签批资料。 */
@Service
@RequiredArgsConstructor
public class RawMaterialImportService {

    private final ItemRepository items;
    private final RawMaterialProfileRepository profiles;
    private final RawMaterialComponentRepository components;
    private final Validator validator;
    private final DocNoService docNo;
    private final CurrentUser currentUser;
    private final TimeProvider time;
    private final AuditService audit;

    public record ImportReq(@NotEmpty(message = "没有可导入的行") @Size(max = 5000, message = "一次最多导入 5000 行，请分成几个文件") List<RowReq> rows, boolean dryRun) {
    }

    public record RowReq(String itemCode, String kind, String makerName, String tradeName, String grade, String fileRef,
                         String useLimits, String cnName, String inciName, String casNo, BigDecimal pct, BigDecimal maxPct) {

        private RawMaterialKind type() {
            String value = blankToNull(kind);
            for (RawMaterialKind k : RawMaterialKind.values()) {
                if (k.name().equalsIgnoreCase(value) || k.getLabel().equals(value)) {
                    return k;
                }
            }
            return null;
        }

        private ComponentReq component() {
            return blankToNull(cnName) == null && blankToNull(inciName) == null && blankToNull(casNo) == null && pct == null && maxPct == null
                    ? null : new ComponentReq(cnName, inciName, casNo, pct, maxPct);
        }

        private RegisterReq registration(List<ComponentReq> parts) {
            return new RegisterReq(type(), makerName, tradeName, grade, fileRef, useLimits, null, parts);
        }
    }

    private record Line(int number, RowReq row) {
        RowError error(String message) {
            return new RowError(number, blankToNull(row.itemCode()), message);
        }
    }

    private record Group(String code, Source source) {
    }

    private record Pending(Long itemId, Source source) {
    }

    private record Draft(Long itemId, RegisterReq request, List<RawMaterialComponent> parts) {
    }

    // 不标 @LocksFirst：先按编码只查标量，避免把旧物料放进持久化上下文。按 id 升序锁住后，
    // 用读已提交查待签批资料，避免可重复读沿用等锁前的快照，漏掉另一笔刚提交的登记。
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ImportResult importRows(ImportReq req) {
        List<RowError> errors = new ArrayList<>();
        Map<Group, List<Line>> groups = new LinkedHashMap<>();
        for (int i = 0; i < req.rows().size(); i++) {
            RowReq row = req.rows().get(i);
            if (row == null) {
                errors.add(new RowError(i + 2, null, "空行，请填写物料编码、类型和生产商"));
                continue;
            }
            Group group = new Group(key(row.itemCode()), new Source(row.makerName(), row.grade()));
            groups.computeIfAbsent(group, k -> new ArrayList<>()).add(new Line(i + 2, row));
        }
        Set<String> codes = groups.keySet().stream().map(Group::code).filter(c -> !c.isEmpty()).collect(Collectors.toSet());
        List<ItemRepository.CodeId> matches = codes.isEmpty() ? List.of() : items.findCodeIds(codes);
        // H2 允许仅大小写不同的编码同时存在，不能替用户任选一个物料。
        Map<String, List<Long>> byCode = matches.stream().collect(Collectors.groupingBy(m -> key(m.getCode()),
                Collectors.mapping(ItemRepository.CodeId::getId, Collectors.toList())));
        List<Long> ids = byCode.values().stream().filter(list -> list.size() == 1).map(list -> list.get(0)).sorted().toList();
        Map<String, Item> locked = ids.isEmpty() ? Map.of() : items.lockByIds(ids).stream()
                .collect(Collectors.toMap(i -> key(i.getCode()), i -> i));
        Set<Pending> pending = ids.isEmpty() ? Set.of() : profiles.findByItemIdInAndStatusOrderById(ids, RawMaterialStatus.PENDING).stream()
                .map(p -> new Pending(p.getItemId(), RawMaterialService.sourceOf(p))).collect(Collectors.toSet());

        List<Draft> drafts = new ArrayList<>();
        groups.forEach((group, lines) -> {
            Item item = locked.get(group.code());
            boolean ambiguous = byCode.getOrDefault(group.code(), List.of()).size() > 1;
            int before = errors.size();
            Line first = lines.get(0);
            if (item != null && pending.contains(new Pending(item.getId(), group.source()))) {
                errors.add(first.error("已有同一生产商、同一规格的资料待签批，请先签批或退回"));
            }
            RawMaterialKind kind = first.row().type();
            List<Line> origins = new ArrayList<>();
            List<ComponentReq> parts = new ArrayList<>();
            for (Line line : lines) {
                validateLine(line, first, item, ambiguous, errors);
                ComponentReq part = line.row().component();
                if (part != null) {
                    origins.add(line);
                    parts.add(part);
                    validateFields(line, part, errors);
                } else if (lines.size() > 1 && (kind == RawMaterialKind.COMPOUND || kind == RawMaterialKind.FRAGRANCE)) {
                    errors.add(line.error("同一份资料写多行时，每行都要填写组分"));
                }
            }
            RegisterReq data = first.row().registration(parts);
            validator.validateValue(RegisterReq.class, "components", parts).forEach(v -> errors.add(first.error(v.getMessage())));
            List<RawMaterialComponent> result = RawMaterialService.toComponents(data, (number, message) ->
                    errors.add((number == 0 ? first : origins.get(number - 1)).error(message)));
            if (errors.size() == before) {
                drafts.add(new Draft(item.getId(), data, result));
            }
        });
        errors.sort(Comparator.comparingInt(RowError::line));
        boolean apply = errors.isEmpty() && !req.dryRun();
        if (apply) {
            save(drafts, req.rows().size());
        }
        return new ImportResult(req.rows().size(), drafts.size(), 0, apply, errors);
    }

    private void validateLine(Line line, Line first, Item item, boolean ambiguous, List<RowError> errors) {
        RowReq row = line.row();
        if (blankToNull(row.itemCode()) == null) {
            errors.add(line.error("请填写物料编码"));
        } else if (ambiguous) {
            errors.add(line.error("物料编码对应多个物料，请核对大小写和物料档案"));
        } else if (item == null) {
            errors.add(line.error("物料编码不存在，请先登记物料"));
        } else if (item.getItemType() != ItemType.RM) {
            errors.add(line.error(item.getName() + " 不是原料，不用登记原料资料"));
        }
        validateFields(line, row.registration(null), errors);
        if (line == first) {
            return;
        }
        RowReq head = first.row();
        RawMaterialKind kind = head.type();
        if (kind == RawMaterialKind.SINGLE || kind == RawMaterialKind.WATER) {
            errors.add(line.error(kind.getLabel() + "只能写一行"));
        }
        List<String> different = new ArrayList<>();
        if (kind != row.type()) different.add("类型");
        if (!Objects.equals(blankToNull(head.tradeName()), blankToNull(row.tradeName()))) different.add("商品名");
        if (!Objects.equals(blankToNull(head.fileRef()), blankToNull(row.fileRef()))) different.add("安全信息文件");
        if (!Objects.equals(blankToNull(head.useLimits()), blankToNull(row.useLimits()))) different.add("使用限制");
        if (!different.isEmpty()) {
            errors.add(line.error(String.join("、", different) + "与同组首行不一致"));
        }
    }

    private static final Map<String, String> LABELS = Map.of("makerName", "生产商", "tradeName", "商品名", "grade", "质量规格",
            "fileRef", "安全信息文件", "useLimits", "使用限制", "cnName", "组分中文名", "inciName", "组分 INCI", "casNo", "CAS 号");

    private void validateFields(Line line, Object data, List<RowError> errors) {
        validator.validate(data).forEach(v -> {
            String field = v.getPropertyPath().toString();
            String message = v.getMessage();
            if ("kind".equals(field) && blankToNull(line.row().kind()) != null) {
                message = "无法识别原料类型，请填单一成分、复配原料、香精或生产用水";
            } else if (v.getConstraintDescriptor().getAnnotation() instanceof Size size) {
                message = LABELS.get(field) + "最多 " + size.max() + " 字";
            }
            errors.add(line.error(message));
        });
    }

    private void save(List<Draft> drafts, int total) {
        List<String> numbers = docNo.nextBatch("RMF", time.today(), drafts.size());
        String by = currentUser.usernameOrSystem();
        LocalDateTime now = time.now();
        List<RawMaterialProfile> batch = new ArrayList<>();
        for (Draft draft : drafts) {
            batch.add(RawMaterialService.pendingProfile(draft.itemId(), draft.request(), numbers.get(batch.size()), by, now));
        }
        profiles.saveAll(batch);
        List<RawMaterialComponent> parts = new ArrayList<>();
        for (int i = 0; i < drafts.size(); i++) {
            Long id = batch.get(i).getId();
            for (RawMaterialComponent part : drafts.get(i).parts()) {
                part.setProfileId(id);
                parts.add(part);
            }
        }
        components.saveAll(parts);
        audit.log("批量导入原料资料", batch.size() + " 份原料资料", total + " 行，单号 " + numbers.get(0) + " 至 "
                + numbers.get(numbers.size() - 1) + "，待质量安全负责人签批");
    }
}
