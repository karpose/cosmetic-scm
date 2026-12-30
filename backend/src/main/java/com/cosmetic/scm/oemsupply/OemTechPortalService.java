package com.cosmetic.scm.oemsupply;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.cosmetic.scm.attachment.Attachment;
import com.cosmetic.scm.attachment.AttachmentRepository;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ArtworkStatus;
import com.cosmetic.scm.domain.ContractStatus;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.domain.SpecStatus;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.oemcontract.OemContract;
import com.cosmetic.scm.oemcontract.OemContractProduct;
import com.cosmetic.scm.oemcontract.OemContractProductRepository;
import com.cosmetic.scm.oemcontract.OemContractRepository;
import com.cosmetic.scm.plm.LabelArtwork;
import com.cosmetic.scm.plm.LabelArtworkRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.quality.QualitySpec;
import com.cosmetic.scm.quality.QualitySpecLine;
import com.cosmetic.scm.quality.QualitySpecLineRepository;
import com.cosmetic.scm.quality.QualitySpecRepository;
import com.cosmetic.scm.security.CurrentUser;

import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 受托生产企业门户技术资料（成品出厂检验标准 + 已批准标签设计稿版本确认与只读附件下载）。
 * 仅下发本厂当前有效（未到期）合同或进行中且已生效可见委托单对应的成品检验项目与标签设计稿，严禁暴露配方配比与内部成本。
 */
@Service
@RequiredArgsConstructor
public class OemTechPortalService {

    private final OemContractRepository contracts;
    private final OemContractProductRepository contractProducts;
    private final MfgOrderRepository orders;
    private final QualitySpecRepository specs;
    private final QualitySpecLineRepository specLines;
    private final LabelArtworkRepository artworks;
    private final OemArtworkAckRepository artworkAcks;
    private final AttachmentRepository attachments;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record SpecLineView(int lineNo, String name, String method, String unit, BigDecimal minValue, BigDecimal maxValue, String criteria,
                               boolean factoryTest) {
    }

    public record FgSpecView(Long specId, String specNo, Long fgItemId, String fgCode, String fgName, Integer versionNo, String samplingPlan,
                             LocalDateTime approvedAt, List<SpecLineView> lines) {
    }

    public record ArtworkFileRef(Long id, String fileName, long sizeBytes) {
    }

    public record ArtworkView(Long artworkId, String artworkNo, Long fgItemId, String fgCode, String fgName, Long pkItemId, String pkCode, String pkName,
                              Integer versionNo, String changeNote, String makerMarkLabel, LocalDateTime approvedAt,
                              boolean acked, String ackedBy, LocalDateTime ackedAt, String ackNote, List<ArtworkFileRef> files) {
    }

    public record TechOverview(List<FgSpecView> fgSpecs, List<ArtworkView> artworks, long pendingArtworkCount) {
    }

    public record AckReq(@Size(max = 300, message = "确认说明最多 300 字") String note) {
    }

    @Transactional(readOnly = true)
    public TechOverview overview() {
        return overviewFor(currentUser.portalPartnerId());
    }

    /** 供受托厂门户及每日邮件提醒共用，按受托厂 ID 计算当前授权的成品检验标准与标签设计稿签收情况。 */
    @Transactional(readOnly = true)
    public TechOverview overviewFor(Long factoryId) {
        Set<Long> fgIds = authorizedFgIds(factoryId);
        if (fgIds.isEmpty()) {
            return new TechOverview(List.of(), List.of(), 0);
        }
        Map<Long, Item> im = lookup.itemMap();

        // 1) 成品生效质量标准（突出出厂检验项目）
        List<QualitySpec> activeSpecs = specs.findByItemIdInAndStatusIn(fgIds, List.of(SpecStatus.EFFECTIVE));
        Map<Long, List<QualitySpecLine>> linesBySpec = activeSpecs.isEmpty() ? Map.of()
                : specLines.findBySpecIdIn(activeSpecs.stream().map(QualitySpec::getId).toList()).stream()
                .sorted(Comparator.comparing(QualitySpecLine::getLineNo))
                .collect(Collectors.groupingBy(QualitySpecLine::getSpecId));
        List<FgSpecView> specViews = activeSpecs.stream()
                .sorted(Comparator.comparing(QualitySpec::getSpecNo))
                .map(s -> {
                    Item fg = im.get(s.getItemId());
                    List<SpecLineView> ls = linesBySpec.getOrDefault(s.getId(), List.of()).stream()
                            .map(l -> new SpecLineView(l.getLineNo(), l.getName(), l.getMethod(), l.getUnit(),
                                    l.getMinValue(), l.getMaxValue(), l.getCriteria(), l.isFactoryTest()))
                            .toList();
                    return new FgSpecView(s.getId(), s.getSpecNo(), s.getItemId(), fg == null ? null : fg.getCode(), fg == null ? null : fg.getName(),
                            s.getVersionNo(), s.getSamplingPlan(), s.getApprovedAt(), ls);
                }).toList();

        // 2) 已批准标签设计稿、签收状态与只读附件列表
        List<LabelArtwork> approvedArtworks = artworks.findByFgItemIdInAndStatus(fgIds, ArtworkStatus.APPROVED);
        List<Long> artIds = approvedArtworks.stream().map(LabelArtwork::getId).toList();
        Map<Long, OemArtworkAck> ackMap = artIds.isEmpty() ? Map.of()
                : artworkAcks.findByFactoryIdAndArtworkIdIn(factoryId, artIds).stream()
                .collect(Collectors.toMap(OemArtworkAck::getArtworkId, Function.identity()));
        Map<Long, List<ArtworkFileRef>> filesByArt = artIds.isEmpty() ? Map.of()
                : attachments.findByOwnerTypeAndOwnerIdInOrderByIdDesc(OwnerType.LABEL_ARTWORK, artIds).stream()
                .collect(Collectors.groupingBy(Attachment::getOwnerId,
                        Collectors.mapping(a -> new ArtworkFileRef(a.getId(), a.getFileName(), a.getSizeBytes()), Collectors.toList())));
        List<ArtworkView> artworkViews = approvedArtworks.stream()
                .sorted(Comparator.comparing(LabelArtwork::getId).reversed())
                .map(a -> {
                    Item fg = im.get(a.getFgItemId());
                    Item pk = im.get(a.getPkItemId());
                    OemArtworkAck ack = ackMap.get(a.getId());
                    return new ArtworkView(a.getId(), a.getArtworkNo(), a.getFgItemId(), fg == null ? null : fg.getCode(), fg == null ? null : fg.getName(),
                            a.getPkItemId(), pk == null ? null : pk.getCode(), pk == null ? null : pk.getName(), a.getVersionNo(), a.getChangeNote(),
                            a.getMakerMark() == null ? null : a.getMakerMark().getLabel(), a.getApprovedAt(),
                            ack != null, ack == null ? null : ack.getAckedBy(), ack == null ? null : ack.getAckedAt(), ack == null ? null : ack.getNote(),
                            filesByArt.getOrDefault(a.getId(), List.of()));
                }).toList();
        long pendingArtworks = artworkViews.stream().filter(a -> !a.acked()).count();
        return new TechOverview(specViews, artworkViews, pendingArtworks);
    }

    /** 受托厂门户确认已收到并按最新版标签设计稿执行包材印刷/贴标。先锁设计稿行（事务第一句），未授权一律按不存在处理。 */
    @LocksFirst
    @Transactional
    public ArtworkView ackArtwork(Long artworkId, AckReq req) {
        LabelArtwork a = artworks.lockById(artworkId)
                .filter(x -> x.getStatus() == ArtworkStatus.APPROVED)
                .orElseThrow(() -> BizException.notFound("标签设计稿"));
        Long factoryId = currentUser.portalPartnerId();
        Set<Long> fgIds = authorizedFgIds(factoryId);
        if (!fgIds.contains(a.getFgItemId())) {
            throw BizException.notFound("标签设计稿");
        }
        OemArtworkAck ack = artworkAcks.findByArtworkIdAndFactoryId(artworkId, factoryId).orElseGet(OemArtworkAck::new);
        ack.setArtworkId(artworkId);
        ack.setFactoryId(factoryId);
        ack.setAckedBy(currentUser.usernameOrSystem());
        ack.setAckedAt(time.now());
        ack.setNote(req == null || req.note() == null || req.note().isBlank() ? null : req.note().trim());
        artworkAcks.save(ack);
        audit.log("受托厂确认标签设计稿版本", a.getArtworkNo(), "v" + a.getVersionNo() + (ack.getNote() == null ? "" : "，" + ack.getNote()));
        return overviewFor(factoryId).artworks().stream().filter(v -> v.artworkId().equals(artworkId)).findFirst().orElseThrow();
    }

    /** 仅包含当前有效（未到期）委托合同覆盖的成品，以及进行中且对受托厂可见的委托单成品；不含已完工历史单和待审批单。 */
    public Set<Long> authorizedFgIds(Long factoryId) {
        LocalDate today = time.today();
        Set<Long> fgIds = new LinkedHashSet<>();
        List<OemContract> activeContracts = contracts.findByFactoryIdInAndStatusIn(List.of(factoryId), List.of(ContractStatus.ACTIVE)).stream()
                .filter(c -> c.getValidTo() == null || !today.isAfter(c.getValidTo()))
                .toList();
        if (!activeContracts.isEmpty()) {
            contractProducts.findByContractIdIn(activeContracts.stream().map(OemContract::getId).toList())
                    .forEach(p -> fgIds.add(p.getFgItemId()));
        }
        orders.findByFactoryIdAndMoTypeAndStatusIn(factoryId, MoType.OEM, List.of(MoStatus.PLANNED, MoStatus.ISSUED)).stream()
                .filter(MfgOrder::visibleToFactory)
                .forEach(m -> fgIds.add(m.getProductId()));
        return fgIds;
    }
}
