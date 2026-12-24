package com.cosmetic.scm.approvedlist;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.cosmetic.scm.approvedlist.ApprovedMaterialService.RegisterReq;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ApprovedMaterialStatus;
import com.cosmetic.scm.domain.rules.ApprovedSourceRule;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterImportService.ImportResult;
import com.cosmetic.scm.master.MasterImportService.RowError;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.security.CurrentUser;

import jakarta.validation.Validator;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 批量导入合格物料供应商名录，每行一条，导入后都是待签批。有一行不对就整份不写。 */
@Service
@RequiredArgsConstructor
public class ApprovedMaterialImportService {

    private final ApprovedMaterialRepository entries;
    private final PartnerRepository partners;
    private final ItemRepository items;
    private final Validator validator;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record ImportReq(@NotEmpty(message = "没有可导入的行") @Size(max = 2000, message = "一次最多导入 2000 行，请分成几个文件") List<RowReq> rows, boolean dryRun) {
    }

    public record RowReq(String supplierCode, String itemCode, String makerName, String makerAddress, String qualityReq, String basis) {
    }

    // 不标 @LocksFirst：先按编码只查 id，再按 id 顺序锁供应商，锁到以后才查名录
    @Transactional
    public ImportResult importRows(ImportReq req) {
        Map<String, List<Long>> supplierIds = ids(partners::findCodeIds, req.rows().stream().map(r -> r == null ? null : r.supplierCode()).toList(),
                PartnerRepository.CodeId::getCode, PartnerRepository.CodeId::getId);
        Map<String, List<Long>> itemIds = ids(items::findCodeIds, req.rows().stream().map(r -> r == null ? null : r.itemCode()).toList(),
                ItemRepository.CodeId::getCode, ItemRepository.CodeId::getId);
        Set<Long> toLock = supplierIds.values().stream().flatMap(List::stream).collect(Collectors.toSet());
        Map<Long, Partner> pm = toLock.isEmpty() ? Map.of() : partners.lockByIds(toLock).stream().collect(Collectors.toMap(Partner::getId, p -> p));
        Map<Long, Item> im = items.findAllById(itemIds.values().stream().flatMap(List::stream).toList()).stream().collect(Collectors.toMap(Item::getId, i -> i));
        // 待签批的不能重复登记；已在名录内、内容又一样的也不用再导
        Map<String, List<ApprovedMaterial>> existing = pm.isEmpty() ? Map.of() : entries.findBySupplierIdInOrderById(pm.keySet()).stream()
                .collect(Collectors.groupingBy(a -> source(a.getSupplierId(), a.getItemId(), a.getMakerName())));

        List<RowError> errors = new ArrayList<>();
        List<Map.Entry<Long, RegisterReq>> drafts = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < req.rows().size(); i++) {
            int line = i + 2;
            RowReq r = req.rows().get(i);
            if (r == null) {
                errors.add(new RowError(line, null, "空行，请填写供应商编码、物料编码和生产企业"));
                continue;
            }
            String code = blank(r.supplierCode()) ? r.itemCode() : r.supplierCode().trim() + (blank(r.itemCode()) ? "" : " / " + r.itemCode().trim());
            int before = errors.size();
            Long sid = one(supplierIds, r.supplierCode(), "供应商编码", line, code, errors);
            Long iid = one(itemIds, r.itemCode(), "物料编码", line, code, errors);
            RegisterReq data = new RegisterReq(iid == null ? 0L : iid, r.makerName(), r.makerAddress(), r.qualityReq(), r.basis());
            validator.validate(data).forEach(v -> errors.add(new RowError(line, code, v.getMessage())));
            if (errors.size() > before) {
                continue;
            }
            String bad = ApprovedMaterialService.notListable(pm.get(sid), im.get(iid));
            String key = source(sid, iid, r.makerName());
            if (bad != null) {
                errors.add(new RowError(line, code, bad));
            } else if (!seen.add(key)) {
                errors.add(new RowError(line, code, "和前面的行重复（同一供应商、物料和生产企业）"));
            } else if (existing.getOrDefault(key, List.of()).stream().anyMatch(a -> a.getStatus() == ApprovedMaterialStatus.PENDING)) {
                errors.add(new RowError(line, code, "已有一条待签批，请先签批或退回"));
            } else if (existing.getOrDefault(key, List.of()).stream().anyMatch(a -> a.getStatus() == ApprovedMaterialStatus.APPROVED && same(a, r))) {
                errors.add(new RowError(line, code, "已在名录内，内容也一样，请从文件里删掉这一行"));
            } else {
                drafts.add(Map.entry(sid, data));
            }
        }
        boolean apply = errors.isEmpty() && !req.dryRun();
        if (apply) {
            save(drafts);
        }
        return new ImportResult(req.rows().size(), drafts.size(), 0, apply, errors);
    }

    private void save(List<Map.Entry<Long, RegisterReq>> drafts) {
        List<String> numbers = docNo.nextBatch("AML", time.today(), drafts.size());
        String by = currentUser.usernameOrSystem();
        LocalDateTime now = time.now();
        List<ApprovedMaterial> list = new ArrayList<>();
        for (int i = 0; i < drafts.size(); i++) {
            list.add(ApprovedMaterialService.pending(drafts.get(i).getKey(), drafts.get(i).getValue(), numbers.get(i), by, now));
        }
        entries.saveAll(list);
        audit.log("批量导入合格物料供应商", list.size() + " 条名录", "单号 " + numbers.get(0) + " 至 " + numbers.get(numbers.size() - 1) + "，待质量安全负责人签批");
    }

    private static boolean same(ApprovedMaterial a, RowReq r) {
        return a.getQualityReq().equals(r.qualityReq().trim()) && a.getBasis().equals(r.basis().trim())
                && Objects.equals(a.getMakerAddress(), blank(r.makerAddress()) ? null : r.makerAddress().trim());
    }

    private static String source(Long supplierId, Long itemId, String maker) {
        return supplierId + ":" + itemId + ":" + ApprovedSourceRule.makerKey(maker);
    }

    private static Long one(Map<String, List<Long>> ids, String code, String label, int line, String ref, List<RowError> errors) {
        if (blank(code)) {
            errors.add(new RowError(line, ref, "请填写" + label));
            return null;
        }
        List<Long> found = ids.getOrDefault(norm(code), List.of());
        if (found.size() == 1) {
            return found.get(0);
        }
        errors.add(new RowError(line, ref, label + " " + code.trim() + (found.isEmpty() ? " 不存在，请先在主数据登记" : " 对应多条主数据，请核对大小写")));
        return null;
    }

    private static <T> Map<String, List<Long>> ids(Function<Collection<String>, List<T>> query, List<String> codes, Function<T, String> code, Function<T, Long> id) {
        Set<String> wanted = codes.stream().filter(c -> !blank(c)).map(ApprovedMaterialImportService::norm).collect(Collectors.toSet());
        Map<String, List<Long>> out = new HashMap<>();
        if (!wanted.isEmpty()) {
            query.apply(wanted).forEach(x -> out.computeIfAbsent(norm(code.apply(x)), k -> new ArrayList<>()).add(id.apply(x)));
        }
        return out;
    }

    private static String norm(String code) {
        return code.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
