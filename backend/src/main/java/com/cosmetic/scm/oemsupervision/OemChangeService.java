package com.cosmetic.scm.oemsupervision;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.CapaSource;
import com.cosmetic.scm.domain.CapaStatus;
import com.cosmetic.scm.domain.CapaType;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.OemChangeSource;
import com.cosmetic.scm.domain.OemChangeStatus;
import com.cosmetic.scm.domain.OemChangeType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.qms.Capa;
import com.cosmetic.scm.qms.CapaRepository;
import com.cosmetic.scm.qms.DeviationService;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

/**
 * 受托生产企业的生产条件、生产能力发生变化后的评估（《化妆品生产质量管理规范》第五十三条第二款；检查要点委托生产版第 10 项）。
 * 知道变化的岗位登记，质量安全负责人输入密码评估（不能是登记人）：仍满足、整改后满足（生成 CAPA）、不再满足（停止委托）。
 * 停止委托后不能下新的委托单、不能首次发料，没有开关（{@link OemStops}）；已经发料的单怎么处理写在评估里，由企业安排。
 * 恢复要质量安全负责人重新评估签批。写操作先锁这条记录（事务第一句）。规则见 docs/PLM-默认规则.md。
 */
@Service
@RequiredArgsConstructor
public class OemChangeService {

    private final OemChangeRepository changes;
    private final MfgOrderRepository orders;
    private final CapaRepository capas;
    private final DeviationService deviations;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record CreateReq(@NotNull(message = "请选择受托生产企业") Long factoryId,
                            @NotEmpty(message = "请勾选哪方面变了") Set<@NotNull(message = "请勾选哪方面变了") OemChangeType> types,
                            @NotNull(message = "请选择怎么知道的") OemChangeSource source, @NotNull(message = "请选择发现日期") LocalDate foundOn,
                            @NotBlank(message = "请写明变化情况") @Size(max = 1000, message = "变化情况最多 1000 字") String description) {
    }

    /** 受托厂门户主动申报：受托厂由登录账号绑定，来源固定为受托厂告知。 */
    public record PortalCreateReq(@NotEmpty(message = "请勾选哪方面变了") Set<@NotNull(message = "请勾选哪方面变了") OemChangeType> types,
                                  @NotNull(message = "请选择发生/发现日期") LocalDate foundOn,
                                  @NotBlank(message = "请写明变化情况") @Size(max = 1000, message = "变化情况最多 1000 字") String description) {
    }

    public record CapaPart(@NotNull(message = "请选择纠正还是预防") CapaType actionType,
                           @NotBlank(message = "请填写整改措施") @Size(max = 900, message = "整改措施最多 900 字") String description,
                           @NotBlank(message = "请填写整改负责人") @Size(max = 64, message = "负责人最多 64 个字") String owner,
                           @NotNull(message = "请选择整改期限") LocalDate dueDate) {
    }

    /** result 只能是 SATISFIED、CONDITIONAL、STOPPED。 */
    public record AssessReq(@NotNull(message = "请选择评估结论") OemChangeStatus result,
                            @NotBlank(message = "请写明评估意见") @Size(max = 1000, message = "评估意见最多 1000 字") String opinion,
                            @Size(max = 1000, message = "在做委托单的处理最多 1000 字") String ordersPlan,
                            @Size(max = 500, message = "更换受托厂的安排最多 500 字") String replacement, @Valid CapaPart capa,
                            @NotBlank(message = "请输入签批密码") String password) {
    }

    public record ResumeReq(@NotBlank(message = "请写明重新评估的情况和依据") @Size(max = 1000, message = "重新评估的情况最多 1000 字") String note,
                            @NotBlank(message = "请输入签批密码") String password) {
    }

    public record CancelReq(@NotBlank(message = "请写明撤回原因") @Size(max = 300, message = "撤回原因最多 300 个字") String reason) {
    }

    public record Option(String code, String label) {
    }

    /** openOrders：这家受托厂现在没完工的委托单。 */
    public record ChangeView(Long id, String changeNo, Long factoryId, String factoryName, List<OemChangeType> types, String typeLabels, OemChangeSource source,
                             String sourceLabel, LocalDate foundOn, String description, OemChangeStatus status, String statusLabel, String createdBy,
                             LocalDateTime createdAt, String opinion, String ordersPlan, String replacement, String capaNo, String capaStatusLabel, boolean capaOpen,
                             String assessedBy, LocalDateTime assessedAt, String resumeNote, String resumedBy, LocalDateTime resumedAt, String cancelReason,
                             String cancelledBy, LocalDateTime cancelledAt, List<String> openOrders) {
    }

    /** 受托厂门户视图：不含品牌方内部评估意见、在产单处理方案、换厂方案、撤回原因与内部 CAPA 编号。 */
    public record PortalChangeView(Long id, String changeNo, List<OemChangeType> types, String typeLabels, OemChangeSource source,
                                   String sourceLabel, LocalDate foundOn, String description, OemChangeStatus status, String statusLabel,
                                   LocalDateTime createdAt, LocalDateTime assessedAt, LocalDateTime resumedAt) {
    }

    public record Overview(List<ChangeView> changes, List<Option> types, List<Option> sources) {
    }

    @Transactional(readOnly = true)
    public Overview overview() {
        return new Overview(views(changes.findTop300ByOrderByIdDesc()), Arrays.stream(OemChangeType.values()).map(t -> new Option(t.name(), t.getLabel())).toList(),
                Arrays.stream(OemChangeSource.values()).map(t -> new Option(t.name(), t.getLabel())).toList());
    }

    @Transactional(readOnly = true)
    public ChangeView get(Long id) {
        return view(changes.findById(id).orElseThrow(() -> BizException.notFound("受托厂条件变化")));
    }

    @Transactional(readOnly = true)
    public List<ChangeView> byStatus(OemChangeStatus status) {
        return views(changes.findByStatusOrderById(status));
    }

    @Transactional(readOnly = true)
    public List<ChangeView> exportRows(LocalDate from, LocalDate to) {
        return views(changes.findByFoundOnBetweenOrderByIdDesc(from == null ? LocalDate.of(1000, 1, 1) : from, to == null ? time.today() : to));
    }

    /** 受托厂门户查看本厂条件变化申报与评估状态（已脱敏，不含内部评估与换厂安排）。 */
    @Transactional(readOnly = true)
    public List<PortalChangeView> portalList() {
        Long factoryId = currentUser.portalPartnerId();
        return changes.findByFactoryIdOrderByIdDesc(factoryId).stream().map(OemChangeService::portalView).toList();
    }

    /** 受托厂门户主动申报生产条件/能力变化（GMP 第五十三条第二款）。 */
    @Transactional
    public PortalChangeView portalCreate(PortalCreateReq req) {
        Long factoryId = currentUser.portalPartnerId();
        ChangeView created = create(new CreateReq(factoryId, req.types(), OemChangeSource.FACTORY_NOTICE, req.foundOn(), req.description()));
        return new PortalChangeView(created.id(), created.changeNo(), created.types(), created.typeLabels(), created.source(), created.sourceLabel(),
                created.foundOn(), created.description(), created.status(), created.statusLabel(), created.createdAt(), created.assessedAt(), created.resumedAt());
    }

    private static PortalChangeView portalView(OemChange c) {
        return new PortalChangeView(c.getId(), c.getChangeNo(),
                Arrays.stream(c.getChangeTypes().split(",")).map(OemChangeType::valueOf).toList(), labels(c),
                c.getSource(), c.getSource().getLabel(), c.getFoundOn(), c.getDescription(),
                c.getStatus(), c.getStatus().getLabel(), c.getCreatedAt(), c.getAssessedAt(), c.getResumedAt());
    }

    @Transactional
    public ChangeView create(CreateReq req) {
        Partner f = lookup.partner(req.factoryId());
        if (f.getKind() != PartnerKind.OEM) {
            throw new BizException(f.getName() + " 不是受托生产企业");
        }
        if (req.foundOn().isAfter(time.today())) {
            throw new BizException("发现日期不能晚于今天");
        }
        OemChange c = new OemChange();
        c.setChangeNo(docNo.next("BH", time.today()));
        c.setFactoryId(f.getId());
        c.setChangeTypes(req.types().stream().sorted().map(Enum::name).collect(Collectors.joining(",")));
        c.setSource(req.source());
        c.setFoundOn(req.foundOn());
        c.setDescription(req.description().trim());
        c.setStatus(OemChangeStatus.PENDING);
        c.setCreatedBy(currentUser.usernameOrSystem());
        c.setCreatedAt(time.now());
        changes.save(c);
        audit.log("登记受托厂条件变化", c.getChangeNo(), f.getName() + "，" + labels(c) + "，" + c.getSource().getLabel(), c.getDescription());
        return view(c);
    }

    /** 质量安全负责人评估，不能是登记人。 */
    @LocksFirst
    @Transactional
    public ChangeView assess(Long id, AssessReq req) {
        OemChange c = lock(id);
        requireStatus(c, OemChangeStatus.PENDING, "评估");
        if (req.result() != OemChangeStatus.SATISFIED && req.result() != OemChangeStatus.CONDITIONAL && req.result() != OemChangeStatus.STOPPED) {
            throw new BizException("请选择评估结论：仍满足、整改后满足、停止委托");
        }
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(c.getCreatedBy())) {
            throw new BizException("评估人不能是登记人");
        }
        Partner f = lookup.partner(c.getFactoryId());
        c.setOpinion(req.opinion().trim());
        String extra = "";
        if (req.result() == OemChangeStatus.CONDITIONAL) {
            if (req.capa() == null) {
                throw new BizException("整改后才满足的，请填写整改措施、负责人和期限");
            }
            if (req.capa().dueDate().isBefore(time.today())) {
                throw new BizException("整改期限不能早于今天");
            }
            DeviationService.CapaView capa = deviations.createCapa(new DeviationService.CapaReq(CapaSource.OEM_CHANGE, c.getChangeNo(), null, req.capa().actionType(),
                    "受托厂条件变化（" + f.getName() + "）：" + req.capa().description().trim(), req.capa().owner(), req.capa().dueDate()));
            c.setCapaId(capa.id());
            extra = "，CAPA " + capa.capaNo();
        } else if (req.result() == OemChangeStatus.STOPPED) {
            c.setOrdersPlan(blankToNull(req.ordersPlan()));
            c.setReplacement(blankToNull(req.replacement()));
            if (c.getOrdersPlan() == null || c.getReplacement() == null) {
                throw new BizException("停止委托的，请写明在做的委托单怎么处理，和是否更换受托生产企业（没有在做的单写“无”）");
            }
            extra = "，在做的委托单：" + c.getOrdersPlan() + "；更换受托厂：" + c.getReplacement();
        }
        c.setStatus(req.result());
        c.setAssessedBy(signer.getUsername());
        c.setAssessedAt(time.now());
        changes.save(c);
        audit.log(req.result() == OemChangeStatus.STOPPED ? "评估受托厂条件变化：停止委托" : "评估受托厂条件变化", c.getChangeNo(),
                f.getName() + "，" + req.result().getLabel() + extra, c.getOpinion());
        return view(c);
    }

    /** 重新评估后恢复委托。 */
    @LocksFirst
    @Transactional
    public ChangeView resume(Long id, ResumeReq req) {
        OemChange c = lock(id);
        requireStatus(c, OemChangeStatus.STOPPED, "恢复委托");
        AppUser signer = signature.verify(req.password());
        c.setStatus(OemChangeStatus.RESUMED);
        c.setResumeNote(req.note().trim());
        c.setResumedBy(signer.getUsername());
        c.setResumedAt(time.now());
        changes.save(c);
        audit.log("恢复委托受托厂", c.getChangeNo(), lookup.partner(c.getFactoryId()).getName(), c.getResumeNote());
        return view(c);
    }

    /** 还没评估的登记错了可以撤回，记录保留。 */
    @LocksFirst
    @Transactional
    public ChangeView cancel(Long id, CancelReq req) {
        OemChange c = lock(id);
        requireStatus(c, OemChangeStatus.PENDING, "撤回");
        c.setStatus(OemChangeStatus.CANCELLED);
        c.setCancelReason(req.reason().trim());
        c.setCancelledBy(currentUser.usernameOrSystem());
        c.setCancelledAt(time.now());
        changes.save(c);
        audit.log("撤回受托厂条件变化", c.getChangeNo(), lookup.partner(c.getFactoryId()).getName() + "，登记人 " + c.getCreatedBy(), c.getCancelReason());
        return view(c);
    }

    private OemChange lock(Long id) {
        return changes.lockById(id).orElseThrow(() -> BizException.notFound("受托厂条件变化"));
    }

    private static void requireStatus(OemChange c, OemChangeStatus need, String action) {
        if (c.getStatus() != need) {
            throw new BizException(c.getChangeNo() + " 当前为“" + c.getStatus().getLabel() + "”，不能" + action);
        }
    }

    static String labels(OemChange c) {
        return Arrays.stream(c.getChangeTypes().split(",")).map(t -> OemChangeType.valueOf(t).getLabel()).collect(Collectors.joining("、"));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private ChangeView view(OemChange c) {
        return views(List.of(c)).get(0);
    }

    private List<ChangeView> views(List<OemChange> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Capa> cm = capas.findAllById(list.stream().map(OemChange::getCapaId).filter(Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(Capa::getId, Function.identity()));
        Map<Long, List<String>> open = orders.findByMoTypeAndStatusIn(MoType.OEM, List.of(MoStatus.PLANNED, MoStatus.ISSUED)).stream()
                .collect(Collectors.groupingBy(MfgOrder::getFactoryId, Collectors.mapping(MfgOrder::getMoNo, Collectors.toList())));
        Map<Long, Partner> pm = lookup.partnerMap();
        return list.stream().map(c -> {
            Capa x = c.getCapaId() == null ? null : cm.get(c.getCapaId());
            return new ChangeView(c.getId(), c.getChangeNo(), c.getFactoryId(), pm.get(c.getFactoryId()).getName(),
                    Arrays.stream(c.getChangeTypes().split(",")).map(OemChangeType::valueOf).toList(), labels(c), c.getSource(), c.getSource().getLabel(), c.getFoundOn(),
                    c.getDescription(), c.getStatus(), c.getStatus().getLabel(), c.getCreatedBy(), c.getCreatedAt(), c.getOpinion(), c.getOrdersPlan(), c.getReplacement(),
                    x == null ? null : x.getCapaNo(), x == null ? null : x.getStatus().getLabel(), x != null && x.getStatus() != CapaStatus.VERIFIED, c.getAssessedBy(),
                    c.getAssessedAt(), c.getResumeNote(), c.getResumedBy(), c.getResumedAt(), c.getCancelReason(), c.getCancelledBy(), c.getCancelledAt(),
                    open.getOrDefault(c.getFactoryId(), List.of()));
        }).toList();
    }
}
