package com.cosmetic.scm.mes;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.storage.StorageArea;
import com.cosmetic.scm.storage.StorageAreaRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 生产区域：清场时从这里选。名称登记后不改（批记录里写的是当时的名称），不用的停用；可关联温湿度监测区域。 */
@Service
@RequiredArgsConstructor
public class WorkAreaService {

    private final WorkAreaRepository areas;
    private final LineClearanceRepository clearances;
    private final StorageAreaRepository storageAreas;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record AreaReq(@NotBlank(message = "请填写区域名称") @Size(max = 100) String name,
                          @Size(max = 300) String note,
                          Long storageAreaId) {
        public AreaReq(String name, String note) {
            this(name, note, null);
        }
    }

    public record BindEnvReq(Long storageAreaId, @Size(max = 300) String note) {
    }

    /** usedBy：正在用它的单子，没有的为空。 */
    public record AreaView(Long id, String name, String note, boolean active, String usedBy,
                           Long storageAreaId, String storageAreaName) {
    }

    @Transactional(readOnly = true)
    public List<AreaView> list() {
        List<WorkArea> list = areas.findAllByOrderByName();
        Map<Long, String> saNames = storageAreas.findAllById(
                list.stream().map(WorkArea::getStorageAreaId).filter(java.util.Objects::nonNull).distinct().toList()
        ).stream().collect(Collectors.toMap(StorageArea::getId, s -> s.getCode() + " " + s.getName()));
        return list.stream().map(a -> toView(a, saNames.get(a.getStorageAreaId()))).toList();
    }

    @Transactional
    public AreaView create(AreaReq req) {
        String name = req.name().trim();
        if (areas.existsByNameIgnoreCase(name)) {
            throw new BizException("生产区域 " + name + " 已经登记过");
        }
        String saName = resolveStorageAreaName(req.storageAreaId());
        WorkArea a = new WorkArea();
        a.setName(name);
        a.setNote(req.note() == null || req.note().isBlank() ? null : req.note().trim());
        a.setStorageAreaId(req.storageAreaId());
        a.setActive(true);
        a.setCreatedBy(currentUser.usernameOrSystem());
        a.setCreatedAt(time.now());
        areas.save(a);
        audit.log("登记生产区域", name, saName == null ? a.getNote() : "关联环境监测区：" + saName + (a.getNote() == null ? "" : "；" + a.getNote()));
        return toView(a, saName);
    }

    @Transactional
    @LocksFirst
    public AreaView update(Long id, BindEnvReq req) {
        WorkArea a = areas.lockById(id).orElseThrow(() -> BizException.notFound("生产区域"));
        String saName = resolveStorageAreaName(req.storageAreaId());
        a.setStorageAreaId(req.storageAreaId());
        if (req.note() != null) {
            a.setNote(req.note().isBlank() ? null : req.note().trim());
        }
        areas.save(a);
        audit.log("更新生产区域", a.getName(), saName == null ? "解除环境监测区关联" : "关联环境监测区：" + saName, a.getNote());
        return toView(a, saName);
    }

    @Transactional
    @LocksFirst
    public AreaView setActive(Long id, boolean active) {
        WorkArea a = areas.lockById(id).orElseThrow(() -> BizException.notFound("生产区域"));
        List<String> used = clearances.occupiedBy(id, 0L);
        if (!active && !used.isEmpty()) {
            throw new BizException(a.getName() + " 正在给 " + String.join("、", used) + " 使用，完工后清场以后才能停用");
        }
        a.setActive(active);
        areas.save(a);
        audit.log(active ? "启用生产区域" : "停用生产区域", a.getName(), null);
        return toView(a, resolveStorageAreaName(a.getStorageAreaId()));
    }

    private String resolveStorageAreaName(Long storageAreaId) {
        if (storageAreaId == null) {
            return null;
        }
        StorageArea sa = storageAreas.findById(storageAreaId).orElseThrow(() -> BizException.notFound("环境监测区域"));
        return sa.getCode() + " " + sa.getName();
    }

    private AreaView toView(WorkArea a, String saName) {
        List<String> used = clearances.occupiedBy(a.getId(), 0L);
        return new AreaView(a.getId(), a.getName(), a.getNote(), a.isActive(), used.isEmpty() ? null : String.join("、", used),
                a.getStorageAreaId(), saName);
    }
}
