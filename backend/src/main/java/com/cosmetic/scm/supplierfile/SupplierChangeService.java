package com.cosmetic.scm.supplierfile;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.CapaSource;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.SupplierChangeSource;
import com.cosmetic.scm.domain.SupplierChangeStatus;
import com.cosmetic.scm.domain.SupplierChangeType;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.qms.Capa;
import com.cosmetic.scm.qms.CapaRepository;
import com.cosmetic.scm.qms.DeviationService;
import com.cosmetic.scm.qms.SupplierAuditService.CapaPart;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 物料供应商条件变化的评估。知道变化的岗位登记，质量部门输入密码评估（不能是登记人）：不影响供货、需要整改（生成 CAPA）、
 * 需要重新审核（发现变化那天起登记了审核才算完成）。能不能继续下单只看审核结论，这里不另设停用。规则见 docs/SRM-默认规则.md。
 */
@Service
@RequiredArgsConstructor
public class SupplierChangeService {

    private final SupplierChangeRepository changes;
    private final SupplierFiles files;
    private final CapaRepository capas;
    private final DeviationService deviations;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record Option(String code, String label) {
    }

    public record CreateReq(@NotNull(message = "请选择供应商") Long supplierId,
                            @NotEmpty(message = "请勾选哪方面变了") Set<@NotNull(message = "请勾选哪方面变了") SupplierChangeType> types,
                            @NotNull(message = "请选择怎么知道的") SupplierChangeSource source, @NotNull(message = "请选择发现日期") LocalDate foundOn,
                            @NotBlank(message = "请写明变化情况") @Size(max = 1000, message = "变化情况最多 1000 字") String description,
                            Boolean pauseOrder) {
        public CreateReq(Long supplierId, Set<SupplierChangeType> types, SupplierChangeSource source, LocalDate foundOn, String description) {
            this(supplierId, types, source, foundOn, description, Boolean.FALSE);
        }
    }

    /** result 只能是 NO_IMPACT、CORRECT、REAUDIT。 */
    public record AssessReq(@NotNull(message = "请选择评估结论") SupplierChangeStatus result,
                            @NotBlank(message = "请写明评估意见") @Size(max = 1000, message = "评估意见最多 1000 字") String opinion, @Valid CapaPart capa,
                            @NotBlank(message = "请输入签批密码") String password,
                            Boolean pauseOrder) {
        public AssessReq(SupplierChangeStatus result, String opinion, CapaPart capa, String password) {
            this(result, opinion, capa, password, null);
        }
    }

    public record CancelReq(@NotBlank(message = "请写明撤回原因") @Size(max = 300, message = "撤回原因最多 300 个字") String reason) {
    }

    /** waitingAudit：要重新审核，还没登记审核。pauseOrder：待评估或待重审期间暂停新下单。 */
    public record ChangeView(Long id, String changeNo, Long supplierId, String supplierName, List<SupplierChangeType> types, String typeLabels,
                             SupplierChangeSource source, String sourceLabel, LocalDate foundOn, String description, boolean pauseOrder, SupplierChangeStatus status,
                             String statusLabel, boolean waitingAudit, String createdBy, LocalDateTime createdAt, String opinion, String capaNo,
                             String capaStatusLabel, String assessedBy, LocalDateTime assessedAt, String cancelReason, String cancelledBy, LocalDateTime cancelledAt) {
    }

    public record Overview(List<ChangeView> changes, List<Option> types, List<Option> sources) {
    }

    @Transactional(readOnly = true)
    public Overview overview() {
        return new Overview(views(changes.findTop300ByOrderByIdDesc()), Arrays.stream(SupplierChangeType.values()).map(t -> new Option(t.name(), t.getLabel())).toList(),
                Arrays.stream(SupplierChangeSource.values()).map(t -> new Option(t.name(), t.getLabel())).toList());
    }

    @Transactional(readOnly = true)
    public List<ChangeView> open() {
        return views(files.openChanges());
    }

    @Transactional(readOnly = true)
    public List<ChangeView> exportRows(LocalDate from, LocalDate to) {
        return views(changes.findByFoundOnBetweenOrderByIdDesc(from == null ? LocalDate.of(1000, 1, 1) : from, to == null ? time.today() : to));
    }

    @Transactional
    public ChangeView create(CreateReq req) {
        Partner s = lookup.partner(req.supplierId());
        if (s.getKind() != PartnerKind.SUPPLIER) {
            throw new BizException(s.getName() + " 不是物料供应商" + (s.getKind() == PartnerKind.OEM ? "，受托厂的变化请到“受托生产监督”里登记" : ""));
        }
        if (req.foundOn().isAfter(time.today())) {
            throw new BizException("发现日期不能晚于今天");
        }
        SupplierChange c = new SupplierChange();
        c.setChangeNo(docNo.next("GB", time.today()));
        c.setSupplierId(s.getId());
        c.setChangeTypes(req.types().stream().sorted().map(Enum::name).collect(Collectors.joining(",")));
        c.setSource(req.source());
        c.setFoundOn(req.foundOn());
        c.setDescription(req.description().trim());
        c.setPauseOrder(Boolean.TRUE.equals(req.pauseOrder()));
        c.setStatus(SupplierChangeStatus.PENDING);
        c.setCreatedBy(currentUser.usernameOrSystem());
        c.setCreatedAt(time.now());
        changes.save(c);
        audit.log("登记供应商条件变化", c.getChangeNo(), s.getName() + "，" + labels(c) + "，" + c.getSource().getLabel()
                + (c.isPauseOrder() ? "（已暂停新下单）" : ""), c.getDescription());
        return view(c);
    }

    @LocksFirst
    @Transactional
    public ChangeView assess(Long id, AssessReq req) {
        SupplierChange c = lockPending(id, "评估");
        if (req.result() == SupplierChangeStatus.PENDING || req.result() == SupplierChangeStatus.CANCELLED) {
            throw new BizException("请选择评估结论：不影响供货、需要整改、需要重新审核");
        }
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(c.getCreatedBy())) {
            throw new BizException("评估人不能是登记人");
        }
        Partner s = lookup.partner(c.getSupplierId());
        String extra = "";
        if (req.result() == SupplierChangeStatus.CORRECT) {
            if (req.capa() == null) {
                throw new BizException("需要整改的，请填写整改措施、负责人和期限");
            }
            req.capa().requireDue(time.today());
            DeviationService.CapaView capa = deviations.createCapa(req.capa().toReq(CapaSource.SUPPLIER_CHG, c.getChangeNo(), "供应商条件变化（" + s.getName() + "）："));
            c.setCapaId(capa.id());
            extra = "，CAPA " + capa.capaNo();
        }
        c.setStatus(req.result());
        if (req.result() == SupplierChangeStatus.REAUDIT) {
            if (req.pauseOrder() != null) {
                c.setPauseOrder(req.pauseOrder());
            }
        } else {
            c.setPauseOrder(false);
        }
        c.setOpinion(req.opinion().trim());
        c.setAssessedBy(signer.getUsername());
        c.setAssessedAt(time.now());
        changes.save(c);
        audit.log("评估供应商条件变化", c.getChangeNo(), s.getName() + "，" + req.result().getLabel() + extra
                + (c.isPauseOrder() ? "（重审前暂停新下单）" : ""), c.getOpinion());
        return view(c);
    }

    /** 还没评估的登记错了可以撤回，记录保留。 */
    @LocksFirst
    @Transactional
    public ChangeView cancel(Long id, CancelReq req) {
        SupplierChange c = lockPending(id, "撤回");
        c.setStatus(SupplierChangeStatus.CANCELLED);
        c.setCancelReason(req.reason().trim());
        c.setCancelledBy(currentUser.usernameOrSystem());
        c.setCancelledAt(time.now());
        changes.save(c);
        audit.log("撤回供应商条件变化", c.getChangeNo(), lookup.partner(c.getSupplierId()).getName() + "，登记人 " + c.getCreatedBy(), c.getCancelReason());
        return view(c);
    }

    private SupplierChange lockPending(Long id, String action) {
        SupplierChange c = changes.lockById(id).orElseThrow(() -> BizException.notFound("供应商条件变化"));
        if (c.getStatus() != SupplierChangeStatus.PENDING) {
            throw new BizException(c.getChangeNo() + " 当前为“" + c.getStatus().getLabel() + "”，不能" + action);
        }
        return c;
    }

    private static List<SupplierChangeType> types(SupplierChange c) {
        return Arrays.stream(c.getChangeTypes().split(",")).map(SupplierChangeType::valueOf).toList();
    }

    private static String labels(SupplierChange c) {
        return types(c).stream().map(SupplierChangeType::getLabel).collect(Collectors.joining("、"));
    }

    private ChangeView view(SupplierChange c) {
        return views(List.of(c)).get(0);
    }

    private List<ChangeView> views(List<SupplierChange> list) {
        Map<Long, Capa> cm = capas.findAllById(list.stream().map(SupplierChange::getCapaId).filter(Objects::nonNull).toList()).stream()
                .collect(Collectors.toMap(Capa::getId, Function.identity()));
        Map<Long, LocalDate> audited = files.lastAudits(list);
        Map<Long, Partner> pm = lookup.partnerMap();
        return list.stream().map(c -> {
            Capa x = c.getCapaId() == null ? null : cm.get(c.getCapaId());
            boolean waiting = c.getStatus() == SupplierChangeStatus.REAUDIT && !SupplierFiles.reaudited(c, audited.get(c.getSupplierId()));
            return new ChangeView(c.getId(), c.getChangeNo(), c.getSupplierId(), pm.get(c.getSupplierId()).getName(), types(c), labels(c), c.getSource(),
                    c.getSource().getLabel(), c.getFoundOn(), c.getDescription(), c.isPauseOrder(), c.getStatus(), c.getStatus().getLabel(), waiting, c.getCreatedBy(), c.getCreatedAt(),
                    c.getOpinion(), x == null ? null : x.getCapaNo(), x == null ? null : x.getStatus().getLabel(), c.getAssessedBy(), c.getAssessedAt(),
                    c.getCancelReason(), c.getCancelledBy(), c.getCancelledAt());
        }).toList();
    }
}
