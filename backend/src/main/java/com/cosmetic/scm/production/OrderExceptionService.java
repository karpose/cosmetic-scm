package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.Qty;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.CaseStatus;
import com.cosmetic.scm.domain.DeviationLevel;
import com.cosmetic.scm.domain.InvDocType;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.OemReportStatus;
import com.cosmetic.scm.domain.TxnType;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.InvDoc;
import com.cosmetic.scm.inventory.InvDocLine;
import com.cosmetic.scm.inventory.InvDocLineRepository;
import com.cosmetic.scm.inventory.InvDocRepository;
import com.cosmetic.scm.inventory.InventoryService;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.oemportal.OemReportRepository;
import com.cosmetic.scm.qms.Deviation;
import com.cosmetic.scm.qms.DeviationRepository;
import com.cosmetic.scm.qms.DeviationService;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 发料以后没有按正常流程走完的情况：受托厂寄存仓里的料报废或丢失（登记损耗）、整批没有做成（整批报废）。
 * 都是质量决定，QA / QSO 输入密码签批。
 */
@Service
@RequiredArgsConstructor
public class OrderExceptionService {

    private final MfgOrderRepository orders;
    private final MfgIssueRepository issues;
    private final ProductionService production;
    private final InventoryService inventory;
    private final InvDocRepository docs;
    private final InvDocLineRepository docLines;
    private final OemReportRepository oemReports;
    private final DeviationRepository deviations;
    private final DeviationService deviationService;
    private final MasterLookup lookup;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record LossReq(@NotNull(message = "请选择批次") Long batchId,
                          @NotNull(message = "请填写损耗数量") @Positive @Qty BigDecimal qty,
                          @NotBlank(message = "请填写损耗原因") @Size(max = 300) String reason,
                          @NotBlank(message = "请输入签批密码") String password) {
    }

    public record ScrapOrderReq(@NotBlank(message = "请填写报废原因") @Size(max = 300) String reason,
                                @NotBlank(message = "请输入签批密码") String password) {
    }

    /** 一张单某个批次还没核销的发料：row 是第一条明细，发料仓以它为准。 */
    private record Left(MfgIssue row, BigDecimal qty) {
    }

    /**
     * 登记损耗：寄存仓里发给这张单的料报废、丢失或盘亏。扣寄存仓库存并记到这张单上，之后退库、完工都按剩下的算。
     * 以前在库存作业里已经扣掉的（账面比各单合计少），先抵掉这一部分，不再扣第二次。
     */
    @Transactional
    @LocksFirst
    public void registerLoss(Long moId, LossReq req, AppUser signer) {
        MfgOrder mo = lock(moId);
        if (mo.getStatus() != MoStatus.ISSUED) {
            throw new BizException(mo.getMoNo() + " 当前状态为" + mo.getStatus().getLabel() + "，只有已发料的单子能登记损耗");
        }
        if (mo.getOemWarehouseId() == null) {
            throw new BizException(mo.getMoNo() + " 的料没有进受托厂寄存仓，发料时已经从库存扣掉，不用登记损耗；需要多领的走“超耗补料”");
        }
        Batch b = inventory.batch(req.batchId());
        List<Left> left = left(mo).stream().filter(l -> l.row().getBatchId().equals(b.getId())).toList();
        BigDecimal total = left.stream().map(Left::qty).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (req.qty().compareTo(total) > 0) {
            throw new BizException("批次 " + b.getBatchNo() + " 在 " + mo.getMoNo() + " 上只剩 " + plain(total) + "，损耗数量不能超过它");
        }
        BigDecimal onHand = inventory.lockedQty(b.getId(), mo.getOemWarehouseId());
        BigDecimal kept = issues.heldInConsignment(b.getId(), mo.getOemWarehouseId()).stream().map(MfgIssueRepository.Held::getQty)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal already = kept.subtract(onHand).max(BigDecimal.ZERO).min(req.qty());
        BigDecimal now = req.qty().subtract(already);
        String reason = req.reason().trim();
        String doc = "";
        if (now.signum() > 0) {
            doc = "，报废单 " + scrapDoc(mo, b, now, reason, signer);
        }
        BigDecimal rest = req.qty();
        for (Left l : left) {
            BigDecimal part = l.qty().min(rest);
            if (part.signum() <= 0) {
                break;
            }
            MfgIssue i = new MfgIssue();
            i.setMoId(mo.getId());
            i.setBatchId(b.getId());
            i.setWarehouseId(l.row().getWarehouseId());
            i.setItemId(l.row().getItemId());
            i.setQty(part.negate());
            i.setIssueType(ProductionService.LOSS);
            i.setReason(reason);
            i.setCreatedBy(currentUser.usernameOrSystem());
            i.setCreatedAt(time.now());
            issues.save(i);
            rest = rest.subtract(part);
        }
        audit.log("登记寄存仓损耗", mo.getMoNo(), lookup.item(b.getItemId()).getName() + " " + b.getBatchNo() + "×" + plain(req.qty())
                + "，" + lookup.warehouse(mo.getOemWarehouseId()).getName() + doc
                + (already.signum() > 0 ? "，其中 " + plain(already) + " 以前已在库存作业里扣过，这次不再扣库存" : "")
                + "，签批人 " + signer.getDisplayName(), reason);
    }

    /**
     * 整批报废：已经发料、最后没有成品入库的单子。没退库的料全部核销，发料明细保留（按批号还能查到这批料用在哪里），
     * 单子没有成品批次，也不计加工费。自动生成一份重大偏差，单子上已有没关闭的重大偏差时不重复生成。
     */
    @Transactional
    @LocksFirst
    public void scrapOrder(Long moId, ScrapOrderReq req, AppUser signer) {
        MfgOrder mo = lock(moId);
        if (mo.getStatus() == MoStatus.PLANNED) {
            throw new BizException(mo.getMoNo() + " 还没有发料，直接取消就可以");
        }
        if (mo.getStatus() != MoStatus.ISSUED) {
            throw new BizException(mo.getMoNo() + " 当前状态为" + mo.getStatus().getLabel() + "，不能整批报废");
        }
        if (oemReports.findFirstByMoIdAndStatus(moId, OemReportStatus.SUBMITTED).isPresent()) {
            throw new BizException("受托厂已申报完工，和整批报废对不上，请先核对并退回申报");
        }
        String reason = req.reason().trim();
        List<String> used = new ArrayList<>();
        for (Left l : left(mo)) {
            Batch b = inventory.batch(l.row().getBatchId());
            if (mo.getOemWarehouseId() != null) {
                production.takeFromConsignment(mo, b, l.qty(), TxnType.ISSUE);
            }
            used.add(b.getBatchNo() + "×" + plain(l.qty()));
        }
        mo.setStatus(MoStatus.SCRAPPED);
        mo.setScrapReason(reason);
        mo.setScrappedBy(signer.getUsername());
        mo.setScrappedAt(time.now());
        orders.save(mo);
        production.closeFeeChange(mo, "生产单已整批报废");
        Item fg = lookup.item(mo.getFgItemId());
        String deviationNo = deviations.findByMoId(moId).stream()
                .filter(d -> d.getStatus() == CaseStatus.OPEN && d.getLevel() != DeviationLevel.MINOR).map(Deviation::getDeviationNo).findFirst()
                .orElseGet(() -> deviationService.createForOrder(mo, fg.getName() + " 整批报废",
                        mo.getMoNo() + "，" + lookup.partner(mo.getFactoryId()).getName() + "，计划 " + plain(mo.getPlannedQty()) + "，没有成品入库。原因：" + reason)
                        .getDeviationNo());
        audit.log("生产单整批报废", mo.getMoNo(), fg.getName() + " × " + plain(mo.getPlannedQty()) + "，核销物料：" + (used.isEmpty() ? "无" : String.join("，", used))
                + "，偏差 " + deviationNo + "，签批人 " + signer.getDisplayName(), reason);
    }

    private MfgOrder lock(Long id) {
        return orders.lockById(id).orElseThrow(() -> BizException.notFound("生产单"));
    }

    /** 按批次和发料仓合计，减去退库和已登记的损耗，只留还有剩的。 */
    private List<Left> left(MfgOrder mo) {
        Map<String, Left> net = new LinkedHashMap<>();
        for (MfgIssue i : issues.findByMoIdOrderByIdAsc(mo.getId())) {
            net.merge(i.getBatchId() + "-" + i.getWarehouseId(), new Left(i, i.getQty()), (a, b) -> new Left(a.row(), a.qty().add(b.qty())));
        }
        Collection<Left> all = net.values();
        return all.stream().filter(l -> l.qty().signum() > 0).toList();
    }

    /** 和库存作业的报废同一种单据，盘点报废损益照样能看到。 */
    private String scrapDoc(MfgOrder mo, Batch b, BigDecimal qty, String reason, AppUser signer) {
        InvDoc doc = new InvDoc();
        doc.setDocNo(docNo.next("SC", time.today()));
        doc.setDocType(InvDocType.SCRAP);
        doc.setFromWhId(mo.getOemWarehouseId());
        String text = mo.getMoNo() + " 损耗：" + reason;
        doc.setReason(text.length() > 300 ? text.substring(0, 300) : text);
        doc.setSignedByName(signer.getDisplayName());
        doc.setCreatedBy(currentUser.usernameOrSystem());
        doc.setCreatedAt(time.now());
        docs.save(doc);
        inventory.change(b, mo.getOemWarehouseId(), qty.negate(), TxnType.SCRAP, doc.getDocNo());
        InvDocLine line = new InvDocLine();
        line.setDocId(doc.getId());
        line.setBatchId(b.getId());
        line.setItemId(b.getItemId());
        line.setQty(qty);
        docLines.save(line);
        return doc.getDocNo();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
