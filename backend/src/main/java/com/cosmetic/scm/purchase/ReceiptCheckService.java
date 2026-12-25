package com.cosmetic.scm.purchase;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.CheckResult;
import com.cosmetic.scm.domain.ReceiptCheckItem;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.domain.rules.ReceiptCheckRule;
import com.cosmetic.scm.domain.rules.ReceiptCheckRule.Status;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 来料验收（物料进货查验记录，GMP 第三十条第一款）：收货时逐批核对送货票证、标签、出厂合格证明和外包装，
 * 没来得及登记的在检验放行前补登。放行以后不能再改。
 */
@Service
@RequiredArgsConstructor
public class ReceiptCheckService {

    private final ReceiptCheckRepository checks;
    private final BatchRepository batches;
    private final MasterLookup lookup;
    private final CurrentUser currentUser;
    private final TimeProvider time;
    private final AuditService audit;

    /** results：每一项的结果。 */
    public record CheckReq(@Size(max = 60, message = "送货单号最多 60 字") String deliveryNo,
                           @NotNull(message = "请逐项选择验收结果") Map<ReceiptCheckItem, CheckResult> results,
                           @Size(max = 500, message = "不符情况最多 500 字") String issueNote) {
    }

    /** reason：已经有验收记录、要更正时必填。 */
    public record RegisterReq(@Size(max = 60, message = "送货单号最多 60 字") String deliveryNo,
                              @NotNull(message = "请逐项选择验收结果") Map<ReceiptCheckItem, CheckResult> results,
                              @Size(max = 500, message = "不符情况最多 500 字") String issueNote,
                              @Size(max = 300, message = "更正原因最多 300 字") String reason) {
    }

    public record ItemView(ReceiptCheckItem item, String label, String detail, CheckResult result, String resultLabel) {
    }

    public record CheckView(Long id, String deliveryNo, List<ItemView> items, String issueNote, Status status, String statusLabel,
                            String checkedBy, LocalDateTime checkedAt, String voidedBy, LocalDateTime voidedAt, String voidReason) {
    }

    /** check 为空是没有验收记录；editable：待检的才能登记和更正。 */
    public record RowView(Long batchId, String batchNo, String poNo, String supplierName, String itemCode, String itemName, String itemType,
                          String unit, BigDecimal qty, String extBatchNo, LocalDate mfgDate, LocalDate expDate, String makerName, String coaNo,
                          LocalDateTime receivedAt, BatchStatus batchStatus, String batchStatusLabel, Status status, String statusLabel,
                          boolean editable, CheckView check) {
    }

    /** 一批的验收情况：现在的记录和更正前的历次记录。 */
    public record DetailView(RowView row, List<ItemView> blank, List<CheckView> history) {
    }

    /** 待检的全部列出，其他取最近 300 批。 */
    @Transactional(readOnly = true)
    public List<RowView> list() {
        List<Batch> all = Stream.concat(quarantine().stream(), batches.findTop300BySourceTypeOrderByIdDesc(SourceType.PO).stream())
                .collect(Collectors.toMap(Batch::getId, Function.identity(), (a, b) -> a)).values().stream()
                .sorted(java.util.Comparator.comparing(Batch::getId).reversed()).toList();
        return rows(all);
    }

    /** 采购来的待检批次。 */
    @Transactional(readOnly = true)
    public List<RowView> pending() {
        return rows(quarantine());
    }

    @Transactional(readOnly = true)
    public List<RowView> exportRows(LocalDate from, LocalDate to) {
        return rows(batches.findBySourceTypeAndCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderById(SourceType.PO, from.atStartOfDay(),
                to.plusDays(1).atStartOfDay()));
    }

    @Transactional(readOnly = true)
    public DetailView detail(Long batchId) {
        Batch b = batches.findById(batchId).filter(x -> x.getSourceType() == SourceType.PO).orElseThrow(() -> BizException.notFound("采购批次"));
        Item item = lookup.item(b.getItemId());
        return new DetailView(rows(List.of(b)).get(0),
                ReceiptCheckRule.items(item.getItemType()).stream().map(i -> new ItemView(i, i.getLabel(), i.getDetail(), null, null)).toList(),
                checks.findByBatchIdOrderByIdDesc(batchId).stream().filter(c -> c.getDupKey() == null).map(c -> view(c, item)).toList());
    }

    /** 补登或更正。和检验放行锁同一批次，放行以后不能再改。 */
    @Transactional
    @LocksFirst
    public DetailView register(Long batchId, RegisterReq req) {
        Batch b = batches.lockById(batchId).filter(x -> x.getSourceType() == SourceType.PO).orElseThrow(() -> BizException.notFound("采购批次"));
        if (b.getStatus() != BatchStatus.QUARANTINE) {
            throw new BizException("批次 " + b.getBatchNo() + " 当前为" + b.getStatus().getLabel() + "，只有待检的批次能登记来料验收");
        }
        ReceiptCheck old = checks.findByDupKey(batchId).orElse(null);
        String reason = blankToNull(req.reason());
        if (old != null) {
            if (reason == null) {
                throw new BizException("批次 " + b.getBatchNo() + " 已有验收记录，更正要写原因");
            }
            old.setDupKey(null);
            old.setVoidedBy(currentUser.usernameOrSystem());
            old.setVoidedAt(time.now());
            old.setVoidReason(reason);
            // 先把旧记录的唯一键腾出来，再写新的
            checks.saveAndFlush(old);
        }
        Item item = lookup.item(b.getItemId());
        ReceiptCheck c = save(b, item, new CheckReq(req.deliveryNo(), req.results(), req.issueNote()));
        audit.log(old == null ? "登记来料验收" : "更正来料验收", b.getBatchNo(),
                (old == null ? "" : describe(old, item) + " → ") + describe(c, item), old == null ? c.getIssueNote() : reason);
        return detail(batchId);
    }

    /** 写一条记录，收货时和补登共用。 */
    ReceiptCheck save(Batch b, Item item, CheckReq req) {
        ReceiptCheckRule.problem(item.getItemType(), req.results(), req.issueNote()).ifPresent(m -> {
            throw new BizException(item.getName() + "：" + m);
        });
        ReceiptCheck c = new ReceiptCheck();
        c.setBatchId(b.getId());
        c.setDupKey(b.getId());
        c.setDeliveryNo(blankToNull(req.deliveryNo()));
        c.setResults(req.results());
        if (item.getItemType() != com.cosmetic.scm.domain.ItemType.RM) {
            c.setImportResult(CheckResult.NA);
        }
        // 都符合的不留说明，免得和结果矛盾
        c.setIssueNote(c.status() == Status.ISSUE ? req.issueNote().trim() : null);
        c.setCheckedBy(currentUser.usernameOrSystem());
        c.setCheckedAt(time.now());
        return checks.save(c);
    }

    static String describe(ReceiptCheck c, Item item) {
        if (c.status() == Status.OK) {
            return "都符合";
        }
        return ReceiptCheckRule.items(item.getItemType()).stream().filter(i -> c.results().get(i) == CheckResult.ISSUE)
                .map(ReceiptCheckItem::getLabel).collect(Collectors.joining("、")) + "不符（" + c.getIssueNote() + "）";
    }

    // ---------- 内部 ----------

    private List<Batch> quarantine() {
        return batches.findBySourceTypeAndStatusOrderByIdDesc(SourceType.PO, BatchStatus.QUARANTINE);
    }

    private List<RowView> rows(Collection<Batch> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, ReceiptCheck> byBatch = checks.findByDupKeyIn(list.stream().map(Batch::getId).toList()).stream()
                .collect(Collectors.toMap(ReceiptCheck::getBatchId, Function.identity()));
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        return list.stream().map(b -> {
            Item i = im.get(b.getItemId());
            Partner p = pm.get(b.getPartnerId());
            ReceiptCheck c = byBatch.get(b.getId());
            Status s = c == null ? Status.MISSING : c.status();
            return new RowView(b.getId(), b.getBatchNo(), b.getSourceNo(), p == null ? null : p.getName(), i.getCode(), i.getName(),
                    i.getItemType().name(), i.getUnit(), b.getQtyIn(), b.getExtBatchNo(), b.getMfgDate(), b.getExpDate(), b.getMakerName(),
                    b.getCoaNo(), b.getCreatedAt(), b.getStatus(), b.getStatus().getLabel(), s, s.getLabel(),
                    b.getStatus() == BatchStatus.QUARANTINE, c == null ? null : view(c, i));
        }).toList();
    }

    private static CheckView view(ReceiptCheck c, Item item) {
        Map<ReceiptCheckItem, CheckResult> r = c.results();
        return new CheckView(c.getId(), c.getDeliveryNo(), ReceiptCheckRule.items(item.getItemType()).stream()
                .map(i -> new ItemView(i, i.getLabel(), i.getDetail(), r.get(i), r.get(i).getLabel())).toList(),
                c.getIssueNote(), c.status(), c.status().getLabel(), c.getCheckedBy(), c.getCheckedAt(), c.getVoidedBy(), c.getVoidedAt(), c.getVoidReason());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
