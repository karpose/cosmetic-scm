package com.cosmetic.scm.batchfix;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.batchfix.BatchCorrection.Status;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.FieldDiff;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.CaseStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.RetainStatus;
import com.cosmetic.scm.domain.ShelfFrom;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.domain.rules.BulkRule;
import com.cosmetic.scm.domain.rules.KeyMaterialRule;
import com.cosmetic.scm.domain.rules.ShelfLife;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.keymaterial.RawSampleRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.qms.RetainSampleRepository;
import com.cosmetic.scm.recall.RecallRepository;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class BatchCorrectionService {
    private final BatchRepository batches;
    private final BatchCorrectionRepository corrections;
    private final ItemRepository items;
    private final MfgOrderRepository orders;
    private final RecallRepository recalls;
    private final RetainSampleRepository samples;
    private final RawSampleRepository rawSamples;
    private final TimeProvider time;
    private final CurrentUser user;
    private final SignatureService signature;
    private final DocNoService numbers;
    private final AuditService audit;

    public record Request(@Size(max = 60, message = "外部批号最多 60 字") String extBatchNo,
                          LocalDate mfgDate, LocalDate expDate,
                          @NotBlank(message = "请填写更正原因") @Size(max = 500, message = "更正原因最多 500 字") String reason) {}

    public record Approval(@NotBlank(message = "请输入签批密码") String password) {}
    public record Rejection(@NotBlank(message = "请填写退回原因") @Size(max = 500, message = "退回原因最多 500 字") String note) {}

    public record Impact(String batchNo, String extBatchNo, LocalDate mfgDate, LocalDate expDate,
                         String statusLabel, boolean recalling, LocalDate suggestedExpiry, boolean warning,
                         List<BatchCorrectionRepository.Shipment> shipments,
                         List<BatchCorrectionRepository.Production> production,
                         List<BatchCorrectionRepository.Holding> holdings) {}

    @Transactional(readOnly = true)
    public Impact impact(Long batchId, LocalDate mfgDate, LocalDate expDate) {
        Batch b = batches.findById(batchId).orElseThrow(() -> BizException.notFound("批次"));
        LocalDate suggested = mfgDate == null || mfgDate.equals(b.getMfgDate()) ? null
                : items.findById(b.getItemId()).map(i -> suggestedExpiry(b, i, mfgDate)).orElse(null);
        var shipments = corrections.shipments(batchId);
        LocalDate today = time.today();
        Double ratio = ShelfLife.remainingRatio(mfgDate == null ? b.getMfgDate() : mfgDate, expDate, today);
        boolean shortened = expDate != null && (b.getExpDate() == null || expDate.isBefore(b.getExpDate()));
        // 物料效期不会替代下游成品的效期。
        boolean warning = shortened && (ShelfLife.isExpired(expDate, today) || ratio != null
                && shipments.stream().anyMatch(s -> s.getDirect() && ratio < s.getThreshold() / 100d));
        return new Impact(b.getBatchNo(), b.getExtBatchNo(), b.getMfgDate(), b.getExpDate(), b.getStatus().getLabel(),
                recalls.existsByBatchIdAndStatus(batchId, CaseStatus.OPEN), suggested, warning, shipments,
                corrections.production(batchId), corrections.holdings(batchId));
    }

    /** 料体按使用期限的天数算；有效期从料体配制日期算的成品，改灌装日期不影响有效期，不给建议。 */
    private LocalDate suggestedExpiry(Batch b, Item item, LocalDate mfgDate) {
        if (item.getItemType() == ItemType.SF) {
            return item.getShelfDays() == null ? null : BulkRule.useBy(mfgDate, item.getShelfDays());
        }
        MfgOrder mo = madeBy(b);
        while (mo != null && mo.rework()) {
            mo = batches.findById(mo.getReworkOfBatchId()).map(this::madeBy).orElse(null);
        }
        return mo != null && mo.getShelfFrom() == ShelfFrom.BULK ? null : ShelfLife.expiryFrom(mfgDate, item.getShelfMonths());
    }

    private MfgOrder madeBy(Batch b) {
        return b.getSourceType() == SourceType.MO ? orders.findByMoNo(b.getSourceNo()).orElse(null) : null;
    }

    @LocksFirst
    @Transactional
    public BatchCorrection submit(Long batchId, Request req) {
        Batch b = lock(batchId);
        if (corrections.existsByOpenKey(batchId)) throw new BizException("该批次已有待审批的更正申请");
        BatchCorrection c = new BatchCorrection();
        c.setBatchId(batchId);
        c.setOldExtBatchNo(b.getExtBatchNo());
        c.setOldMfgDate(b.getMfgDate());
        c.setOldExpDate(b.getExpDate());
        String ext = req.extBatchNo() == null ? "" : req.extBatchNo().strip();
        if (!ext.isEmpty() && !ext.equals(b.getExtBatchNo())) c.setNewExtBatchNo(ext);
        if (!Objects.equals(req.mfgDate(), b.getMfgDate())) c.setNewMfgDate(req.mfgDate());
        if (!Objects.equals(req.expDate(), b.getExpDate())) c.setNewExpDate(req.expDate());
        if (c.getNewExtBatchNo() == null && c.getNewMfgDate() == null && c.getNewExpDate() == null)
            throw new BizException("请至少更正一项批次信息，新值须与原值不同");
        validate(c);
        c.setReason(req.reason().strip());
        c.setRequestedBy(user.get().getUsername());
        c.setRequestedAt(time.now());
        c.setCorrectionNo(numbers.next("BC", time.today()));
        c.setStatus(Status.PENDING);
        c.setOpenKey(batchId);
        corrections.save(c);
        audit.log("申请更正批次信息", b.getBatchNo(), c.getCorrectionNo(), c.getReason());
        return c;
    }

    private void validate(BatchCorrection c) {
        LocalDate mfg = c.getNewMfgDate() == null ? c.getOldMfgDate() : c.getNewMfgDate();
        LocalDate exp = c.getNewExpDate() == null ? c.getOldExpDate() : c.getNewExpDate();
        if (mfg != null && mfg.isAfter(time.today())) throw new BizException("生产日期不能晚于今天");
        if (exp != null && mfg != null && !exp.isAfter(mfg)) throw new BizException("有效期须晚于生产日期");
    }

    private Batch lock(Long id) {
        return batches.lockById(id).orElseThrow(() -> BizException.notFound("批次"));
    }

    private BatchCorrection pending(Long batchId, Long id) {
        BatchCorrection c = corrections.lockByIdAndBatchId(id, batchId)
                .orElseThrow(() -> BizException.notFound("批次更正申请"));
        if (c.getStatus() != Status.PENDING) throw new BizException("该申请已处理，请刷新列表");
        return c;
    }

    private void independent(BatchCorrection c, String actor) {
        if (actor.equals(c.getRequestedBy())) throw new BizException("申请人不能审批本人的更正申请");
    }

    @LocksFirst
    @Transactional
    public BatchCorrection approve(Long batchId, Long id, Approval req) {
        Batch b = lock(batchId);
        BatchCorrection c = pending(batchId, id);
        String actor = signature.verify(req.password()).getUsername();
        independent(c, actor);
        if (!Objects.equals(b.getExtBatchNo(), c.getOldExtBatchNo())
                || !Objects.equals(b.getMfgDate(), c.getOldMfgDate())
                || !Objects.equals(b.getExpDate(), c.getOldExpDate())) {
            return finish(c, b, Status.REJECTED, actor, "批次信息已变化，请核对后重新申请", "");
        }
        validate(c);
        var before = fields(b);
        if (c.getNewExtBatchNo() != null) b.setExtBatchNo(c.getNewExtBatchNo());
        if (c.getNewMfgDate() != null) b.setMfgDate(c.getNewMfgDate());
        if (c.getNewExpDate() != null) {
            b.setExpDate(c.getNewExpDate());
            samples.lockForCorrection(batchId, RetainStatus.HELD)
                    .forEach(s -> s.setRetainUntil(ShelfLife.retainUntil(b.getExpDate())));
            rawSamples.lockValid(batchId, RetainStatus.HELD)
                    .ifPresent(s -> s.setRetainUntil(KeyMaterialRule.corrected(s.getRetainUntil(), c.getOldExpDate(), b.getExpDate(), s.getKeepMonths())));
        }
        return finish(c, b, Status.CORRECTED, actor, null, FieldDiff.of(before, fields(b)));
    }

    private Map<String, Object> fields(Batch b) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("外部批号", b.getExtBatchNo());
        values.put("生产日期", b.getMfgDate());
        values.put("有效期", b.getExpDate());
        return values;
    }

    @LocksFirst
    @Transactional
    public BatchCorrection reject(Long batchId, Long id, Rejection req) {
        Batch b = lock(batchId);
        BatchCorrection c = pending(batchId, id);
        String actor = user.get().getUsername();
        independent(c, actor);
        return finish(c, b, Status.REJECTED, actor, req.note().strip(), "");
    }

    @LocksFirst
    @Transactional
    public BatchCorrection withdraw(Long batchId, Long id) {
        Batch b = lock(batchId);
        BatchCorrection c = pending(batchId, id);
        String actor = user.get().getUsername();
        if (!actor.equals(c.getRequestedBy())) throw new BizException("仅申请人可撤回更正申请");
        return finish(c, b, Status.WITHDRAWN, actor, null, "");
    }

    private BatchCorrection finish(BatchCorrection c, Batch b, Status status, String actor, String note, String diff) {
        c.setStatus(status);
        c.setOpenKey(null);
        c.setDecidedBy(actor);
        c.setDecidedAt(time.now());
        c.setDecisionNote(note);
        String action = switch (status) {
            case CORRECTED -> "签批更正批次信息";
            case REJECTED -> "退回批次更正申请";
            case WITHDRAWN -> "撤回批次更正申请";
            case PENDING -> throw new IllegalArgumentException();
        };
        audit.log(action, b.getBatchNo(),
                c.getCorrectionNo() + " 申请人 " + c.getRequestedBy() + " " + (note == null ? diff : note), c.getReason());
        return c;
    }
}
