package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.RetainStatus;
import com.cosmetic.scm.domain.RetainTxnType;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 留样台账。上市放行时自动入账，保存期 = 有效期 + 6 个月（GMP 第十八条）。
 * 支持领用、领用归还、留样移库，以及双人监销（申请销毁 → 另一位质量人员验密监销确认）；保存期满前不能销毁。
 */
@Service
@RequiredArgsConstructor
public class RetainService {

    private final RetainSampleRepository samples;
    private final RetainTxnRepository txns;
    private final RetainSiteRepository sites;
    private final BatchRepository batches;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;
    private final RetainObservationService observations;

    public record UseReq(@NotNull @Min(1) Integer qty,
                         @NotBlank(message = "请填写领用原因") @Size(max = 300) String reason) {
    }

    public record ReturnReq(@NotNull @Min(1) Integer qty,
                            @NotBlank(message = "请填写归还说明") @Size(max = 300) String reason) {
    }

    public record TransferReq(@NotNull(message = "请选择目标留样地点") Long targetSiteId,
                              @NotBlank(message = "请填写新的存放位置") @Size(max = 100) String newLocation,
                              @NotBlank(message = "请填写移库原因") @Size(max = 300) String reason) {
    }

    public record DestroyRequestReq(@NotBlank(message = "请填写销毁原因和拟采用方式") @Size(max = 300) String reason) {
    }

    public record DestroyConfirmReq(@NotBlank(message = "请填写现场监销人") @Size(max = 64) String witness,
                                    @Size(max = 300) String reason,
                                    @NotBlank(message = "请输入签批密码") String password) {
    }

    public record DestroyReq(@NotBlank(message = "请填写销毁方式和监督人") @Size(max = 300) String reason,
                             @NotBlank(message = "请输入签批密码") String password) {
    }

    public record TxnView(Long id, RetainTxnType txnType, String txnTypeLabel, int qty, String reason, String doneBy, LocalDateTime doneAt) {
    }

    public record SampleView(Long id, Long batchId, String batchNo, String itemName, int qty, int remainingQty, Long siteId, String siteName, String location,
                             LocalDate retainUntil, boolean expired, RetainStatus status, String statusLabel, List<TxnView> txns,
                             LocalDate retainedOn, LocalDate expDate, RetainObservationService.ObserveStatus observe,
                             List<RetainObservationService.ObservationView> observations,
                             String destroyRequestedBy, LocalDateTime destroyRequestedAt, String destroyReason, String destroyWitness) {
    }

    @Transactional(readOnly = true)
    public List<SampleView> list() {
        return toViews(samples.findAllByOrderByRetainUntilAsc());
    }

    /** 全部留样，导出用。 */
    @Transactional(readOnly = true)
    public List<SampleView> listAll() {
        return toViews(samples.findAllByOrderByRetainUntilAsc());
    }

    /** 保存期已满、还没销毁的留样。 */
    @Transactional(readOnly = true)
    public List<SampleView> dueForDestruction() {
        LocalDate today = time.today();
        return toViews(samples.findByStatus(RetainStatus.HELD).stream().filter(s -> s.getRetainUntil().isBefore(today)).toList());
    }

    @LocksFirst
    @Transactional
    public SampleView use(Long id, UseReq req) {
        RetainSample s = require(id);
        if (s.getStatus() != RetainStatus.HELD) {
            throw new BizException("这份留样当前为" + s.getStatus().getLabel());
        }
        if (req.qty() > s.getRemainingQty()) {
            throw new BizException("留样只剩 " + s.getRemainingQty() + " 件");
        }
        s.setRemainingQty(s.getRemainingQty() - req.qty());
        if (s.getRemainingQty() == 0) {
            s.setStatus(RetainStatus.USED_UP);
        }
        samples.save(s);
        record(s, RetainTxnType.USE, req.qty(), req.reason(), currentUser.usernameOrSystem());
        audit.log("领用留样", batchNo(s), req.qty() + " 件，剩余 " + s.getRemainingQty() + " 件", req.reason().trim());
        return toViews(List.of(s)).get(0);
    }

    /** 留样领用后归还。 */
    @LocksFirst
    @Transactional
    public SampleView returnSample(Long id, ReturnReq req) {
        RetainSample s = require(id);
        if (s.getStatus() == RetainStatus.DESTROYED) {
            throw new BizException("留样已销毁，不能归还");
        }
        if (s.getRemainingQty() + req.qty() > s.getQty()) {
            throw new BizException("归还数量超出原始留样总量（原始 " + s.getQty() + " 件，当前剩 " + s.getRemainingQty() + " 件）");
        }
        s.setRemainingQty(s.getRemainingQty() + req.qty());
        if (s.getStatus() == RetainStatus.USED_UP) {
            s.setStatus(RetainStatus.HELD);
        }
        samples.save(s);
        record(s, RetainTxnType.RETURN, req.qty(), req.reason(), currentUser.usernameOrSystem());
        audit.log("归还留样", batchNo(s), req.qty() + " 件，剩余 " + s.getRemainingQty() + " 件", req.reason().trim());
        return toViews(List.of(s)).get(0);
    }

    /** 留样合规移库（更换留样地点与存放位置）。 */
    @LocksFirst
    @Transactional
    public SampleView transferSite(Long id, TransferReq req) {
        RetainSample s = require(id);
        if (s.getStatus() != RetainStatus.HELD) {
            throw new BizException("只有在库留样才能移库");
        }
        RetainSite target = sites.findById(req.targetSiteId()).orElseThrow(() -> BizException.notFound("目标留样地点"));
        if (!target.isActive()) {
            throw new BizException("目标留样地点 " + target.getName() + " 已停用");
        }
        String oldLoc = (s.getSiteId() == null ? "" : sites.findById(s.getSiteId()).map(RetainSite::getName).orElse("") + " ")
                + (s.getLocation() == null ? "" : s.getLocation());
        s.setSiteId(target.getId());
        s.setLocation(req.newLocation().trim());
        samples.save(s);
        record(s, RetainTxnType.TRANSFER, s.getRemainingQty(), "移至 " + target.getName() + " " + s.getLocation() + "：" + req.reason().trim(),
                currentUser.usernameOrSystem());
        audit.log("留样移库", batchNo(s), oldLoc.trim() + " → " + target.getName() + " " + s.getLocation(), req.reason().trim());
        return toViews(List.of(s)).get(0);
    }

    /** 双人监销第一步：发起销毁申请。 */
    @LocksFirst
    @Transactional
    public SampleView requestDestroy(Long id, DestroyRequestReq req) {
        RetainSample s = require(id);
        if (s.getStatus() != RetainStatus.HELD) {
            throw new BizException("这份留样当前为" + s.getStatus().getLabel() + "，不能申请销毁");
        }
        if (!s.getRetainUntil().isBefore(time.today())) {
            throw new BizException("留样要保存到 " + s.getRetainUntil() + "，保存期满后才能申请销毁");
        }
        s.setDestroyRequestedBy(currentUser.usernameOrSystem());
        s.setDestroyRequestedAt(time.now());
        s.setDestroyReason(req.reason().trim());
        samples.save(s);
        audit.log("申请销毁留样", batchNo(s), s.getRemainingQty() + " 件，待另一位质量人员监销确认", s.getDestroyReason());
        return toViews(List.of(s)).get(0);
    }

    /** 双人监销第二步：另一位质量人员验密确认销毁并记录现场监销人。 */
    @LocksFirst
    @Transactional
    public SampleView confirmDestroy(Long id, DestroyConfirmReq req, AppUser signer) {
        RetainSample s = require(id);
        if (s.getStatus() != RetainStatus.HELD) {
            throw new BizException("这份留样当前为" + s.getStatus().getLabel() + "，不能销毁");
        }
        if (s.getDestroyRequestedBy() == null) {
            throw new BizException("请先发起留样销毁申请，再由另一人确认销毁");
        }
        if (signer.getUsername().equals(s.getDestroyRequestedBy())) {
            throw new BizException("留样销毁确认人不能是销毁申请人（须双人监销）");
        }
        if (req.witness().trim().equalsIgnoreCase(signer.getUsername()) || req.witness().trim().equalsIgnoreCase(signer.getDisplayName())) {
            throw new BizException("现场监销人不能与确认签批人相同");
        }
        int qty = s.getRemainingQty();
        String note = (req.reason() == null || req.reason().isBlank() ? s.getDestroyReason() : req.reason().trim())
                + "（监销人：" + req.witness().trim() + "）";
        s.setRemainingQty(0);
        s.setStatus(RetainStatus.DESTROYED);
        s.setDestroyWitness(req.witness().trim());
        samples.save(s);
        record(s, RetainTxnType.DESTROY, qty, note, signer.getDisplayName());
        audit.log("双人监销销毁留样", batchNo(s), qty + " 件，确认人 " + signer.getDisplayName() + "，监销人 " + s.getDestroyWitness(), note);
        return toViews(List.of(s)).get(0);
    }

    @LocksFirst
    @Transactional
    public SampleView destroy(Long id, DestroyReq req, AppUser signer) {
        RetainSample s = require(id);
        if (s.getStatus() != RetainStatus.HELD) {
            throw new BizException("这份留样当前为" + s.getStatus().getLabel() + "，不能销毁");
        }
        if (!s.getRetainUntil().isBefore(time.today())) {
            throw new BizException("留样要保存到 " + s.getRetainUntil() + "，保存期满后才能销毁");
        }
        int qty = s.getRemainingQty();
        s.setRemainingQty(0);
        s.setStatus(RetainStatus.DESTROYED);
        samples.save(s);
        record(s, RetainTxnType.DESTROY, qty, req.reason(), signer.getDisplayName());
        audit.log("销毁留样", batchNo(s), qty + " 件，签批人 " + signer.getDisplayName(), req.reason().trim());
        return toViews(List.of(s)).get(0);
    }

    private void record(RetainSample s, RetainTxnType type, int qty, String reason, String by) {
        RetainTxn t = new RetainTxn();
        t.setSampleId(s.getId());
        t.setTxnType(type);
        t.setQty(qty);
        t.setReason(reason.trim());
        t.setDoneBy(by);
        t.setDoneAt(time.now());
        txns.save(t);
    }

    private String batchNo(RetainSample s) {
        return batches.findById(s.getBatchId()).map(Batch::getBatchNo).orElse("—");
    }

    private RetainSample require(Long id) {
        return samples.lockById(id).orElseThrow(() -> BizException.notFound("留样记录"));
    }

    private List<SampleView> toViews(List<RetainSample> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Batch> bm = batches.findAllById(list.stream().map(RetainSample::getBatchId).toList())
                .stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, List<RetainTxn>> tm = txns.findBySampleIdInOrderByIdAsc(list.stream().map(RetainSample::getId).toList())
                .stream().collect(Collectors.groupingBy(RetainTxn::getSampleId));
        Map<Long, RetainSite> sm = sites.findAll().stream().collect(Collectors.toMap(RetainSite::getId, Function.identity()));
        LocalDate today = time.today();
        Map<Long, RetainObservationService.ObserveStatus> obs = observations.statusOf(list, bm, today);
        Map<Long, List<RetainObservationService.ObservationView>> hist = observations.historyOf(list.stream().map(RetainSample::getId).toList());
        return list.stream().map(s -> {
            Batch b = bm.get(s.getBatchId());
            RetainSite site = s.getSiteId() == null ? null : sm.get(s.getSiteId());
            return new SampleView(s.getId(), s.getBatchId(), b.getBatchNo(), lookup.item(b.getItemId()).getName(), s.getQty(),
                    s.getRemainingQty(), s.getSiteId(), site == null ? null : site.getName(), s.getLocation(), s.getRetainUntil(), s.getRetainUntil().isBefore(today), s.getStatus(),
                    s.getStatus().getLabel(), tm.getOrDefault(s.getId(), List.of()).stream()
                    .map(t -> new TxnView(t.getId(), t.getTxnType(), t.getTxnType().getLabel(), t.getQty(), t.getReason(), t.getDoneBy(), t.getDoneAt()))
                    .toList(), s.getCreatedAt().toLocalDate(), b.getExpDate(), obs.get(s.getId()), hist.getOrDefault(s.getId(), List.of()),
                    s.getDestroyRequestedBy(), s.getDestroyRequestedAt(), s.getDestroyReason(), s.getDestroyWitness());
        }).toList();
    }
}
