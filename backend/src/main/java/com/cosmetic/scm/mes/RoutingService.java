package com.cosmetic.scm.mes;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.Qty;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.RoutingStatus;
import com.cosmetic.scm.domain.rules.RoutingDiff;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.production.OwnProductionRepository;
import com.cosmetic.scm.production.OwnProductionService;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 自产成品的工艺路线。限度、关键工序、设备要求都会影响批记录和放行，所以改动要质量安全负责人签批才生效，
 * 每一版都保留。写操作先锁成品行，同一成品只有一个待签批、一个生效版本。
 */
@Service
@RequiredArgsConstructor
public class RoutingService {

    private final RoutingStepRepository steps;
    private final RoutingStepIpcRepository stepIpcs;
    private final RoutingVersionRepository versions;
    private final ItemRepository items;
    private final OwnProductionRepository own;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    /** 单条过程检验项（支持定量 NUMERIC 和定性 QUALITATIVE）。 */
    public record IpcReq(@NotBlank(message = "请填写过程检验项目名称") @Size(max = 80) String name,
                         @Size(max = 20) String valueType,
                         @Qty BigDecimal ipcMin,
                         @Qty BigDecimal ipcMax,
                         @Size(max = 20) String ipcUnit,
                         @Size(max = 200) String expectedText) {
    }

    public record IpcView(Long id, int seqNo, String name, String valueType, BigDecimal ipcMin,
                          BigDecimal ipcMax, String ipcUnit, String expectedText) {
    }

    public record StepReq(@NotBlank(message = "请填写工序名称") @Size(max = 100) String name,
                          @Size(max = 500) String instruction,
                          boolean critical,
                          @Size(max = 60) String ipcName,
                          @Qty BigDecimal ipcMin,
                          @Qty BigDecimal ipcMax,
                          @Size(max = 20) String ipcUnit,
                          boolean requiresEquipment,
                          boolean bulkStep,
                          @Valid List<IpcReq> ipcs) {

        public StepReq(String name, String instruction, boolean critical, String ipcName, BigDecimal ipcMin, BigDecimal ipcMax, String ipcUnit,
                       boolean requiresEquipment, boolean bulkStep) {
            this(name, instruction, critical, ipcName, ipcMin, ipcMax, ipcUnit, requiresEquipment, bulkStep, null);
        }

        public StepReq(String name, String instruction, boolean critical, String ipcName, BigDecimal ipcMin, BigDecimal ipcMax, String ipcUnit,
                       boolean requiresEquipment) {
            this(name, instruction, critical, ipcName, ipcMin, ipcMax, ipcUnit, requiresEquipment, false, null);
        }

        public StepReq(String name, String instruction, boolean critical, String ipcName, BigDecimal ipcMin, BigDecimal ipcMax, String ipcUnit) {
            this(name, instruction, critical, ipcName, ipcMin, ipcMax, ipcUnit, false, false, null);
        }
    }

    public record SubmitReq(@NotEmpty(message = "至少一道工序") @Valid List<StepReq> steps,
                            @NotBlank(message = "请填写变更说明") @Size(max = 300) String changeNote) {
    }

    /** approve 为 false 是退回，要写原因。 */
    public record DecideReq(boolean approve, @Size(max = 300) String note, @NotBlank(message = "请输入签批密码") String password) {
    }

    public record StepView(int stepNo, String name, String instruction, boolean critical, String ipcName,
                           BigDecimal ipcMin, BigDecimal ipcMax, String ipcUnit, boolean requiresEquipment, boolean bulkStep,
                           List<IpcView> ipcs) {
    }

    /** changes：待签批的是和现行版本比，其他的是和上一个生效过的版本比。 */
    public record VersionView(Long id, int versionNo, RoutingStatus status, String statusLabel, String changeNote, String submittedBy, LocalDateTime submittedAt,
                              String decidedBy, LocalDateTime decidedAt, String decideNote, List<StepView> steps, List<String> changes) {
    }

    public record PendingRow(Long id, Long fgItemId, String fgCode, String fgName, int versionNo, String submittedBy, LocalDateTime submittedAt, String changeNote) {
    }

    /** 当前生效的工序，没有签批过的为空。 */
    @Transactional(readOnly = true)
    public List<StepView> current(Long fgItemId) {
        List<RoutingStep> list = steps.findEffective(fgItemId);
        return views(list, ipcMap(list));
    }

    @Transactional(readOnly = true)
    public List<VersionView> versions(Long fgItemId) {
        List<RoutingVersion> list = versions.findByFgItemIdOrderByVersionNoDesc(fgItemId);
        if (list.isEmpty()) {
            return List.of();
        }
        List<RoutingStep> allSteps = steps.findByVersionIdInOrderByStepNo(list.stream().map(RoutingVersion::getId).toList());
        Map<Long, List<RoutingStepIpc>> ipcsByStep = ipcMap(allSteps);
        Map<Long, List<RoutingStep>> byVersion = allSteps.stream()
                .collect(Collectors.groupingBy(RoutingStep::getVersionId));
        return list.stream().map(v -> {
            List<RoutingStep> before = list.stream()
                    .filter(o -> o.getVersionNo() < v.getVersionNo() && (o.getStatus() == RoutingStatus.EFFECTIVE || o.getStatus() == RoutingStatus.SUPERSEDED))
                    .findFirst().map(o -> byVersion.getOrDefault(o.getId(), List.of())).orElse(List.of());
            List<RoutingStep> now = byVersion.getOrDefault(v.getId(), List.of());
            return new VersionView(v.getId(), v.getVersionNo(), v.getStatus(), v.getStatus().getLabel(), v.getChangeNote(), v.getSubmittedBy(), v.getSubmittedAt(),
                    v.getDecidedBy(), v.getDecidedAt(), v.getDecideNote(), views(now, ipcsByStep),
                    before.isEmpty() ? List.of() : RoutingDiff.between(facts(before, ipcsByStep), facts(now, ipcsByStep)));
        }).toList();
    }

    @Transactional(readOnly = true)
    public List<PendingRow> pending() {
        List<RoutingVersion> list = versions.findByStatusOrderById(RoutingStatus.PENDING);
        Map<Long, Item> im = items.findAllById(list.stream().map(RoutingVersion::getFgItemId).toList()).stream().collect(Collectors.toMap(Item::getId, i -> i));
        return list.stream().map(v -> new PendingRow(v.getId(), v.getFgItemId(), im.get(v.getFgItemId()).getCode(), im.get(v.getFgItemId()).getName(),
                v.getVersionNo(), v.getSubmittedBy(), v.getSubmittedAt(), v.getChangeNote())).toList();
    }

    @Transactional
    @LocksFirst
    public List<VersionView> submit(Long fgItemId, SubmitReq req) {
        Item fg = lock(fgItemId);
        OwnProductionService.requireOn(own.current(), "维护工艺路线");
        if (fg.getItemType() != ItemType.FG) {
            throw new BizException(fg.getName() + " 不是成品");
        }
        check(req.steps());
        if (versions.findFirstByFgItemIdAndStatus(fgItemId, RoutingStatus.PENDING).isPresent()) {
            throw new BizException(fg.getName() + " 已有一版工艺路线等签批，要改的先撤回再提交");
        }
        List<RoutingStep> before = steps.findEffective(fgItemId);
        Map<Long, List<RoutingStepIpc>> beforeIpcs = ipcMap(before);
        List<RoutingVersion> history = versions.findByFgItemIdOrderByVersionNoDesc(fgItemId);
        RoutingVersion v = new RoutingVersion();
        v.setFgItemId(fgItemId);
        v.setVersionNo(history.isEmpty() ? 1 : history.get(0).getVersionNo() + 1);
        v.setStatus(RoutingStatus.PENDING);
        v.setChangeNote(req.changeNote().trim());
        v.setSubmittedBy(currentUser.usernameOrSystem());
        v.setSubmittedAt(time.now());
        List<RoutingStep> now = toSteps(req.steps());
        List<RoutingDiff.Step> nowFacts = toFacts(req.steps());
        List<String> changes = RoutingDiff.between(facts(before, beforeIpcs), nowFacts);
        if (!before.isEmpty() && changes.isEmpty()) {
            throw new BizException("和现行的工艺路线一样，没有要签批的内容");
        }
        versions.save(v);
        now.forEach(s -> s.setVersionId(v.getId()));
        List<RoutingStep> savedSteps = steps.saveAll(now);
        List<RoutingStepIpc> toSaveIpcs = new ArrayList<>();
        for (int i = 0; i < savedSteps.size(); i++) {
            List<IpcReq> reqIpcs = req.steps().get(i).ipcs();
            if (reqIpcs != null && !reqIpcs.isEmpty()) {
                int seq = 0;
                for (IpcReq ir : reqIpcs) {
                    seq++;
                    String vt = normalizeValueType(ir.valueType());
                    RoutingStepIpc item = new RoutingStepIpc();
                    item.setRoutingStepId(savedSteps.get(i).getId());
                    item.setSeqNo(seq);
                    item.setName(ir.name().trim());
                    item.setValueType(vt);
                    if ("NUMERIC".equals(vt)) {
                        item.setIpcMin(ir.ipcMin());
                        item.setIpcMax(ir.ipcMax());
                        item.setIpcUnit(blankToNull(ir.ipcUnit()));
                    } else {
                        item.setExpectedText(blankToNull(ir.expectedText()));
                    }
                    toSaveIpcs.add(item);
                }
            }
        }
        if (!toSaveIpcs.isEmpty()) {
            stepIpcs.saveAll(toSaveIpcs);
        }
        audit.log("提交工艺路线", fg.getCode(), "V" + v.getVersionNo() + "：" + cut(String.join("；", changes)), v.getChangeNote());
        return versions(fgItemId);
    }

    /** 签批人不能是提交人；批准后立即生效，已发料的工单仍按原来的版本。 */
    @Transactional
    @LocksFirst
    public List<VersionView> decide(Long fgItemId, Long versionId, DecideReq req, AppUser signer) {
        Item fg = lock(fgItemId);
        RoutingVersion v = requirePending(fgItemId, versionId);
        if (signer.getUsername().equals(v.getSubmittedBy())) {
            throw new BizException("工艺路线要由提交人以外的质量安全负责人签批");
        }
        String note = req.note() == null || req.note().isBlank() ? null : req.note().trim();
        if (!req.approve() && note == null) {
            throw new BizException("请填写退回原因");
        }
        List<RoutingStep> before = steps.findEffective(fgItemId);
        List<RoutingStep> after = steps.findByVersionIdInOrderByStepNo(List.of(versionId));
        if (req.approve()) {
            versions.findFirstByFgItemIdAndStatus(fgItemId, RoutingStatus.EFFECTIVE).ifPresent(old -> {
                old.setStatus(RoutingStatus.SUPERSEDED);
                versions.save(old);
            });
        }
        v.setStatus(req.approve() ? RoutingStatus.EFFECTIVE : RoutingStatus.REJECTED);
        v.setDecidedBy(signer.getUsername());
        v.setDecidedAt(time.now());
        v.setDecideNote(note);
        versions.save(v);
        audit.log(req.approve() ? "签批工艺路线" : "退回工艺路线", fg.getCode(), "V" + v.getVersionNo() + "，签批人 " + signer.getDisplayName() + "："
                + cut(String.join("；", RoutingDiff.between(facts(before, ipcMap(before)), facts(after, ipcMap(after))))), note);
        return versions(fgItemId);
    }

    @Transactional
    @LocksFirst
    public List<VersionView> withdraw(Long fgItemId, Long versionId) {
        Item fg = lock(fgItemId);
        RoutingVersion v = requirePending(fgItemId, versionId);
        AppUser user = currentUser.get();
        if (!user.getUsername().equals(v.getSubmittedBy()) && !user.hasRole(Role.ADMIN)) {
            throw new BizException("只有提交人或管理员能撤回");
        }
        v.setStatus(RoutingStatus.WITHDRAWN);
        v.setDecidedBy(user.getUsername());
        v.setDecidedAt(time.now());
        versions.save(v);
        audit.log("撤回工艺路线", fg.getCode(), "V" + v.getVersionNo());
        return versions(fgItemId);
    }

    private Item lock(Long fgItemId) {
        return items.lockById(fgItemId).orElseThrow(() -> BizException.notFound("成品"));
    }

    private RoutingVersion requirePending(Long fgItemId, Long versionId) {
        RoutingVersion v = versions.findById(versionId).filter(x -> x.getFgItemId().equals(fgItemId)).orElseThrow(() -> BizException.notFound("工艺路线版本"));
        if (v.getStatus() != RoutingStatus.PENDING) {
            throw new BizException("V" + v.getVersionNo() + " 当前为" + v.getStatus().getLabel() + "，不用再处理");
        }
        return v;
    }

    private Map<Long, List<RoutingStepIpc>> ipcMap(List<RoutingStep> list) {
        if (list.isEmpty()) {
            return Map.of();
        }
        return stepIpcs.findByRoutingStepIdInOrderBySeqNoAsc(list.stream().map(RoutingStep::getId).toList()).stream()
                .collect(Collectors.groupingBy(RoutingStepIpc::getRoutingStepId));
    }

    private static String normalizeValueType(String vt) {
        if (vt == null || vt.isBlank()) {
            return "NUMERIC";
        }
        String u = vt.trim().toUpperCase();
        if (!"NUMERIC".equals(u) && !"QUALITATIVE".equals(u)) {
            throw new BizException("过程检验类型仅支持 NUMERIC（定量）或 QUALITATIVE（定性）");
        }
        return u;
    }

    private static void check(List<StepReq> list) {
        int no = 0;
        for (StepReq s : list) {
            no++;
            if (s.ipcs() != null && !s.ipcs().isEmpty()) {
                for (IpcReq ir : s.ipcs()) {
                    String vt = normalizeValueType(ir.valueType());
                    if ("NUMERIC".equals(vt)) {
                        if (ir.ipcMin() == null && ir.ipcMax() == null) {
                            throw new BizException("第 " + no + " 道工序的定量过程检验“" + ir.name().trim() + "”请至少填写下限或上限");
                        }
                        if (ir.ipcMin() != null && ir.ipcMax() != null && ir.ipcMin().compareTo(ir.ipcMax()) > 0) {
                            throw new BizException("第 " + no + " 道工序“" + ir.name().trim() + "”的下限大于上限");
                        }
                    }
                }
            } else {
                boolean hasName = s.ipcName() != null && !s.ipcName().isBlank();
                if (hasName && s.ipcMin() == null && s.ipcMax() == null) {
                    throw new BizException("第 " + no + " 道工序的过程检验“" + s.ipcName().trim() + "”请至少填写下限或上限");
                }
                if (!hasName && (s.ipcMin() != null || s.ipcMax() != null)) {
                    throw new BizException("第 " + no + " 道工序填了限度，请写明检验项目");
                }
                if (s.ipcMin() != null && s.ipcMax() != null && s.ipcMin().compareTo(s.ipcMax()) > 0) {
                    throw new BizException("第 " + no + " 道工序的下限大于上限");
                }
            }
        }
    }

    private static List<RoutingStep> toSteps(List<StepReq> list) {
        List<RoutingStep> out = new ArrayList<>();
        for (StepReq s : list) {
            RoutingStep r = new RoutingStep();
            r.setStepNo(out.size() + 1);
            r.setName(s.name().trim());
            r.setInstruction(blankToNull(s.instruction()));
            r.setCritical(s.critical());
            if (s.ipcs() != null && !s.ipcs().isEmpty()) {
                // 使用多参数列表时，兼容旧单字段仅在首项为定量时保持为空（统一由 routing_step_ipc 驱动）
                r.setIpcName(null);
                r.setIpcMin(null);
                r.setIpcMax(null);
                r.setIpcUnit(null);
            } else {
                r.setIpcName(blankToNull(s.ipcName()));
                r.setIpcMin(s.ipcMin());
                r.setIpcMax(s.ipcMax());
                r.setIpcUnit(blankToNull(s.ipcUnit()));
            }
            r.setRequiresEquipment(s.requiresEquipment());
            r.setBulkStep(s.bulkStep());
            out.add(r);
        }
        return out;
    }

    private static List<StepView> views(List<RoutingStep> list, Map<Long, List<RoutingStepIpc>> ipcsByStep) {
        return list.stream().map(r -> {
            List<IpcView> iv = ipcsByStep.getOrDefault(r.getId(), List.of()).stream()
                    .map(i -> new IpcView(i.getId(), i.getSeqNo(), i.getName(), i.getValueType(), i.getIpcMin(), i.getIpcMax(), i.getIpcUnit(), i.getExpectedText()))
                    .toList();
            return new StepView(r.getStepNo(), r.getName(), r.getInstruction(), r.isCritical(),
                    r.getIpcName(), r.getIpcMin(), r.getIpcMax(), r.getIpcUnit(), r.isRequiresEquipment(), r.isBulkStep(), iv);
        }).toList();
    }

    private static List<RoutingDiff.Step> facts(List<RoutingStep> list, Map<Long, List<RoutingStepIpc>> ipcsByStep) {
        return list.stream().map(r -> {
            List<RoutingStepIpc> ipcs = ipcsByStep.getOrDefault(r.getId(), List.of());
            String summary = ipcs.isEmpty() ? null : ipcs.stream().map(RoutingService::formatIpc).collect(Collectors.joining("；"));
            return new RoutingDiff.Step(r.getName(), r.getInstruction(), r.isCritical(), r.getIpcName(), r.getIpcMin(), r.getIpcMax(),
                    r.getIpcUnit(), r.isRequiresEquipment(), r.isBulkStep(), summary);
        }).toList();
    }

    private static List<RoutingDiff.Step> toFacts(List<StepReq> list) {
        return list.stream().map(s -> {
            String summary = (s.ipcs() == null || s.ipcs().isEmpty()) ? null
                    : s.ipcs().stream().map(RoutingService::formatIpcReq).collect(Collectors.joining("；"));
            return new RoutingDiff.Step(s.name().trim(), blankToNull(s.instruction()), s.critical(),
                    summary != null ? null : blankToNull(s.ipcName()), summary != null ? null : s.ipcMin(), summary != null ? null : s.ipcMax(),
                    summary != null ? null : blankToNull(s.ipcUnit()), s.requiresEquipment(), s.bulkStep(), summary);
        }).toList();
    }

    private static String formatIpc(RoutingStepIpc i) {
        if ("QUALITATIVE".equals(i.getValueType())) {
            return i.getName() + "（定性" + (i.getExpectedText() == null ? "" : "：" + i.getExpectedText()) + "）";
        }
        String unit = i.getIpcUnit() == null ? "" : " " + i.getIpcUnit();
        String range = i.getIpcMin() != null && i.getIpcMax() != null ? plain(i.getIpcMin()) + "–" + plain(i.getIpcMax())
                : i.getIpcMin() != null ? "不低于 " + plain(i.getIpcMin()) : "不高于 " + plain(i.getIpcMax());
        return i.getName() + " " + range + unit;
    }

    private static String formatIpcReq(IpcReq i) {
        String vt = normalizeValueType(i.valueType());
        if ("QUALITATIVE".equals(vt)) {
            return i.name().trim() + "（定性" + (blankToNull(i.expectedText()) == null ? "" : "：" + i.expectedText().trim()) + "）";
        }
        String unit = blankToNull(i.ipcUnit()) == null ? "" : " " + i.ipcUnit().trim();
        String range = i.ipcMin() != null && i.ipcMax() != null ? plain(i.ipcMin()) + "–" + plain(i.ipcMax())
                : i.ipcMin() != null ? "不低于 " + plain(i.ipcMin()) : "不高于 " + plain(i.ipcMax());
        return i.name().trim() + " " + range + unit;
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String cut(String s) {
        return s.length() > 3500 ? s.substring(0, 3500) + "…" : s;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
