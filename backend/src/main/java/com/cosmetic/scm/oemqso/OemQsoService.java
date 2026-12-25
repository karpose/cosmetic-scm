package com.cosmetic.scm.oemqso;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.OemReportStatus;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.oemportal.OemReportRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OemQsoService {
    private final PartnerRepository partners;
    private final OemQsoRepository records;
    private final OemQsoOfflineRepository offlines;
    private final BatchRepository batches;
    private final MfgOrderRepository orders;
    private final OemReportRepository reports;
    private final TimeProvider time;
    private final CurrentUser user;
    private final AuditService audit;

    public record RegisterReq(@NotBlank(message = "请填写负责人姓名") @Size(max = 64) String name,
                              @NotNull(message = "请选择任职起始日") LocalDate effectiveFrom,
                              @Size(max = 300) String note) {}
    public record VoidReq(@NotBlank(message = "请写明作废原因") @Size(max = 300) String reason) {}
    public record OfflineReq(@NotBlank(message = "请填写受托厂审核人姓名") @Size(max = 64) String reviewer,
                             @NotNull(message = "请选择负责人审核日期") LocalDate reviewedDate,
                             @NotBlank(message = "请写明依据的受托厂记录") @Size(max = 300) String evidence) {}

    @Transactional(readOnly = true)
    public List<OemQso> list(Long partnerId) {
        return records.findByPartnerIdOrderByEffectiveFromDescIdDesc(partnerId);
    }

    private Partner lockFactory(Long id) {
        Partner factory = partners.lockById(id).orElseThrow(() -> BizException.notFound("往来单位"));
        if (factory.getKind() != PartnerKind.OEM && factory.getKind() != PartnerKind.OWN_FACTORY) {
            throw new BizException("只能为受托生产企业或自有工厂登记质量安全负责人");
        }
        return factory;
    }

    @Transactional
    public OemQso register(Long partnerId, RegisterReq req) {
        Partner factory = lockFactory(partnerId);
        if (req.name() == null || req.name().isBlank()) throw new BizException("请填写负责人姓名");
        if (req.effectiveFrom() == null) throw new BizException("请选择任职起始日");
        var history = records.findByPartnerIdAndVoidedFalseOrderByEffectiveFromDesc(partnerId);
        String ended = "";
        if (!history.isEmpty()) {
            OemQso last = history.get(0);
            if (!req.effectiveFrom().isAfter(last.getEffectiveFrom())) {
                throw new BizException("任职起始日必须晚于上一任起始日 " + last.getEffectiveFrom());
            }
            if (last.getEffectiveTo() == null || !last.getEffectiveTo().isBefore(req.effectiveFrom())) {
                last.setEffectiveTo(req.effectiveFrom().minusDays(1));
                ended = "，上一任 " + last.getName() + " 任至 " + last.getEffectiveTo();
            }
        }
        OemQso q = new OemQso();
        q.setPartnerId(partnerId);
        q.setName(req.name().strip());
        q.setEffectiveFrom(req.effectiveFrom());
        q.setNote(req.note());
        q.setCreatedAt(time.now());
        q.setCreatedBy(user.usernameOrSystem());
        records.save(q);
        audit.log("登记受托厂质量安全负责人", factory.getCode(), "登记号 " + q.getId() + "，"
                + q.getName() + " 自 " + q.getEffectiveFrom() + " 任职" + ended, req.note());
        return q;
    }

    @Transactional(readOnly = true)
    public List<OemQsoOffline> offlineList(Long batchId) {
        return offlines.findByBatchIdOrderByIdDesc(batchId);
    }

    /**
     * 受托厂申报没有声明负责人审核的（不用门户、V59 以前的申报），质量部门核对受托厂的纸质审核记录后登记。
     * 先锁批次（事务第一句），和上市放行互斥；只能登记待上市放行的批次，申报里已有声明的不能另行登记。
     */
    @Transactional
    public OemQsoOffline registerOffline(Long batchId, OfflineReq req) {
        Batch b = lockPendingOemBatch(batchId);
        MfgOrder mo = orders.findByMoNo(b.getSourceNo()).filter(m -> m.getMoType() == MoType.OEM)
                .orElseThrow(() -> new BizException("只有委托生产的批次需要登记受托厂负责人审核"));
        reports.findFirstByBatchIdAndStatus(batchId, OemReportStatus.ACCEPTED).filter(r -> r.isQsoReviewed()).ifPresent(r -> {
            throw new BizException("受托厂申报已声明由 " + r.getQsoReviewer() + " 于 " + r.getQsoReviewedDate()
                    + " 审核，不能另行登记。姓名对不上时请核实往来单位的任职登记");
        });
        if (!offlines.findByBatchIdInAndVoidedFalse(List.of(batchId)).isEmpty()) {
            throw new BizException("批次 " + b.getBatchNo() + " 已经登记过，登记有误请先作废");
        }
        if (req.reviewer() == null || req.reviewer().isBlank()) throw new BizException("请填写受托厂审核人姓名");
        if (req.evidence() == null || req.evidence().isBlank()) throw new BizException("请写明依据的受托厂记录");
        if (req.reviewedDate() == null) throw new BizException("请选择负责人审核日期");
        if (req.reviewedDate().isAfter(time.today()) || (b.getMfgDate() != null && req.reviewedDate().isBefore(b.getMfgDate()))) {
            throw new BizException("负责人审核日期不能早于生产日期 " + b.getMfgDate() + "，也不能晚于今天");
        }
        OemQsoOffline o = new OemQsoOffline();
        o.setBatchId(batchId);
        o.setMoId(mo.getId());
        o.setReviewer(req.reviewer().strip());
        o.setReviewedDate(req.reviewedDate());
        o.setEvidence(req.evidence().strip());
        o.setCreatedBy(user.usernameOrSystem());
        o.setCreatedAt(time.now());
        o.setDupKey(batchId);
        offlines.save(o);
        audit.log("登记受托厂负责人线下审核", b.getBatchNo(), mo.getMoNo() + "，" + o.getReviewer() + " 于 "
                + o.getReviewedDate() + " 审核批准生产和质量记录，依据 " + o.getEvidence(), null);
        return o;
    }

    @Transactional
    public OemQsoOffline voidOffline(Long batchId, Long id, VoidReq req) {
        Batch b = lockPendingOemBatch(batchId);
        OemQsoOffline o = offlines.lockByIdAndBatchId(id, batchId).filter(x -> !x.isVoided())
                .orElseThrow(() -> BizException.notFound("有效的线下审核登记"));
        if (req.reason() == null || req.reason().isBlank()) throw new BizException("请写明作废原因");
        o.setVoided(true);
        o.setVoidReason(req.reason().strip());
        o.setVoidedBy(user.usernameOrSystem());
        o.setVoidedAt(time.now());
        o.setDupKey(null);
        audit.log("作废受托厂负责人线下审核", b.getBatchNo(), "登记号 " + id + "，" + o.getReviewer() + " 于 "
                + o.getReviewedDate(), o.getVoidReason());
        return o;
    }

    private Batch lockPendingOemBatch(Long batchId) {
        Batch b = batches.lockById(batchId).orElseThrow(() -> BizException.notFound("批次"));
        if (b.getSourceType() != SourceType.MO) {
            throw new BizException("只有委托生产的批次需要登记受托厂负责人审核");
        }
        if (b.getStatus() != BatchStatus.PENDING_RELEASE) {
            throw new BizException("批次 " + b.getBatchNo() + " 当前为" + b.getStatus().getLabel() + "，只能在上市放行前登记或作废");
        }
        return b;
    }

    @Transactional
    public OemQso invalidate(Long partnerId, Long id, VoidReq req) {
        Partner factory = lockFactory(partnerId);
        OemQso q = records.findByPartnerIdAndVoidedFalseOrderByEffectiveFromDesc(partnerId).stream()
                .filter(r -> r.getId().equals(id)).findFirst().orElseThrow(() -> BizException.notFound("有效任职记录"));
        if (req.reason() == null || req.reason().isBlank()) throw new BizException("请写明作废原因");
        q.setVoided(true);
        q.setVoidReason(req.reason().strip());
        q.setVoidedBy(user.usernameOrSystem());
        q.setVoidedAt(time.now());
        audit.log("作废受托厂质量安全负责人", factory.getCode(), "登记号 " + id + "，" + q.getName(), q.getVoidReason());
        return q;
    }
}
