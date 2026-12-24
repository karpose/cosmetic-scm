package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.Qty;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.FactoryRecordMethod;
import com.cosmetic.scm.domain.MaterialResolution;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 品牌供料到货签收：受托厂按发料明细逐批填实收数量（门户，或品牌方登记线下签收单）。
 * 数量不符或有破损、批号不符的，由质量部门处理以后委托单才能完工或取消；没签收的只提醒。
 * 写操作先锁委托单（事务第一句），和完工、退库、登记损耗串行。
 */
@Service
@RequiredArgsConstructor
public class OemReceiptService {

    private final MfgOrderRepository orders;
    private final MfgIssueRepository issues;
    private final OemMaterialReceiptRepository receipts;
    private final OrderExceptionService exceptions;
    private final BatchRepository batches;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    /** receivedQty 填能用的数量；hasProblem 为真表示数量相符但有破损、批号不符等问题。 */
    public record LineReq(@NotNull(message = "请选择发料明细") Long issueId,
                          @NotNull(message = "请填写实收数量") @PositiveOrZero(message = "实收数量不能为负") @Qty BigDecimal receivedQty,
                          boolean hasProblem,
                          @Size(max = 300, message = "差异说明最多 300 个字") String problemNote) {
    }

    public record SignReq(@NotNull(message = "请选择到货日期") LocalDate receivedOn,
                          @NotEmpty(message = "请至少签收一条") @Size(max = 200, message = "一次最多签收 200 条") List<@Valid @NotNull LineReq> lines) {
    }

    public record OfflineReq(@NotNull(message = "请选择到货日期") LocalDate receivedOn,
                             @NotBlank(message = "请填写受托厂的签收人") @Size(max = 64, message = "签收人最多 64 个字") String receiver,
                             @NotEmpty(message = "请至少签收一条") @Size(max = 200, message = "一次最多签收 200 条") List<@Valid @NotNull LineReq> lines) {
    }

    public record ResolveReq(@NotNull(message = "请选择处理方式") MaterialResolution resolution,
                             @NotBlank(message = "请填写核实情况") @Size(max = 300, message = "核实情况最多 300 个字") String note,
                             @NotBlank(message = "请输入签批密码") String password) {
    }

    /** 已发往受托厂、等签收的一条发料明细。 */
    public record Waiting(Long issueId, Long moId, String moNo, Long factoryId, String factoryName, Long batchId, String batchNo, String itemCode,
                          String itemName, String unit, BigDecimal sentQty, LocalDate sentOn, String typeLabel) {
    }

    public record ReceiptView(Long id, Long moId, String moNo, Long factoryId, String factoryName, String batchNo, String itemCode, String itemName,
                              String unit, BigDecimal sentQty, BigDecimal receivedQty, LocalDate receivedOn, boolean hasProblem, String problemNote,
                              String methodLabel, String receiver, String createdBy, LocalDateTime createdAt, boolean open, boolean canRegisterLoss,
                              MaterialResolution resolution, String resolutionLabel, String resolveNote, String resolvedBy, LocalDateTime resolvedAt) {
    }

    // ---------- 查询 ----------

    @Transactional(readOnly = true)
    public List<Waiting> waiting(Long factoryId) {
        List<MfgIssue> rows = issues.awaitingReceipt();
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, MfgOrder> mm = orders.findAllById(rows.stream().map(MfgIssue::getMoId).distinct().toList()).stream()
                .collect(Collectors.toMap(MfgOrder::getId, Function.identity()));
        Map<Long, Batch> bm = batchMap(rows.stream().map(MfgIssue::getBatchId).toList());
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        return rows.stream().filter(i -> factoryId == null || factoryId.equals(mm.get(i.getMoId()).getFactoryId())).map(i -> {
            MfgOrder m = mm.get(i.getMoId());
            Item it = im.get(i.getItemId());
            LocalDate sentOn = i.getCreatedAt() != null ? i.getCreatedAt().toLocalDate() : m.getIssuedAt() == null ? null : m.getIssuedAt().toLocalDate();
            return new Waiting(i.getId(), m.getId(), m.getMoNo(), m.getFactoryId(), pm.get(m.getFactoryId()).getName(), i.getBatchId(),
                    bm.get(i.getBatchId()).getBatchNo(), it.getCode(), it.getName(), it.getUnit(), i.getQty(), sentOn,
                    "SUPPLEMENT".equals(i.getIssueType()) ? "补料" : "首次发料");
        }).toList();
    }

    @Transactional(readOnly = true)
    public List<ReceiptView> openProblems() {
        return views(receipts.findByHasProblemTrueAndResolvedAtIsNullOrderById());
    }

    @Transactional(readOnly = true)
    public List<ReceiptView> recent() {
        return views(receipts.findTop300ByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<ReceiptView> between(LocalDate from, LocalDate to) {
        return views(receipts.findByReceivedOnBetweenOrderById(from, to));
    }

    @Transactional(readOnly = true)
    public List<ReceiptView> recentOf(Long factoryId) {
        return views(receipts.findTop200ByFactoryIdOrderByIdDesc(factoryId));
    }

    // ---------- 写操作 ----------

    /** 受托厂在门户签收。不是本厂的委托单当“不存在”。 */
    @Transactional
    @LocksFirst
    public void signInPortal(Long moId, SignReq req) {
        MfgOrder mo = orders.lockById(moId).filter(m -> m.getMoType() == MoType.OEM && currentUser.portalPartnerId().equals(m.getFactoryId()))
                .orElseThrow(() -> BizException.notFound("委托单"));
        AppUser u = currentUser.get();
        String name = u.getDisplayName() == null || u.getDisplayName().isBlank() ? u.getUsername() : u.getDisplayName();
        sign(mo, req.receivedOn(), req.lines(), FactoryRecordMethod.PORTAL, name.length() > 64 ? name.substring(0, 64) : name);
    }

    /** 受托厂不用门户时，按签字的送货单或签收单登记。 */
    @Transactional
    @LocksFirst
    public void signOffline(Long moId, OfflineReq req) {
        MfgOrder mo = orders.lockById(moId).filter(m -> m.getMoType() == MoType.OEM).orElseThrow(() -> BizException.notFound("委托单"));
        sign(mo, req.receivedOn(), req.lines(), FactoryRecordMethod.OFFLINE, req.receiver().trim());
    }

    private void sign(MfgOrder mo, LocalDate receivedOn, List<LineReq> lines, FactoryRecordMethod method, String receiver) {
        if (mo.getStatus() != MoStatus.ISSUED) {
            throw new BizException(mo.getMoNo() + " 当前状态为" + mo.getStatus().getLabel() + "，只有已发料的委托单要签收");
        }
        if (receivedOn.isAfter(time.today())) {
            throw new BizException("到货日期不能晚于今天");
        }
        Map<Long, MfgIssue> rows = issues.findByMoIdOrderByIdAsc(mo.getId()).stream().filter(MfgIssue::isNeedReceipt)
                .collect(Collectors.toMap(MfgIssue::getId, Function.identity()));
        Set<Long> signed = receipts.findByIssueIdIn(lines.stream().map(LineReq::issueId).toList()).stream().map(OemMaterialReceipt::getIssueId).collect(Collectors.toSet());
        Map<Long, Batch> bm = batchMap(rows.values().stream().map(MfgIssue::getBatchId).toList());
        Set<Long> seen = new HashSet<>();
        List<String> detail = new ArrayList<>();
        for (LineReq l : lines) {
            MfgIssue i = rows.get(l.issueId());
            if (i == null) {
                throw new BizException("签收的明细不在 " + mo.getMoNo() + " 的发料里，请刷新后重新填写");
            }
            String no = bm.get(i.getBatchId()).getBatchNo();
            if (signed.contains(i.getId()) || !seen.add(i.getId())) {
                throw new BizException(mo.getMoNo() + " 的批次 " + no + " 已经签收过，请刷新");
            }
            if (i.getCreatedAt() != null && receivedOn.isBefore(i.getCreatedAt().toLocalDate())) {
                throw new BizException("到货日期不能早于批次 " + no + " 的发料日期 " + i.getCreatedAt().toLocalDate());
            }
            boolean diff = l.receivedQty().compareTo(i.getQty()) != 0;
            String note = blankToNull(l.problemNote());
            if ((diff || l.hasProblem()) && note == null) {
                throw new BizException("批次 " + no + (diff ? " 发出 " + plain(i.getQty()) + "，实收 " + plain(l.receivedQty()) + "，数量不符" : " 有问题") + "，请写明情况");
            }
            OemMaterialReceipt r = new OemMaterialReceipt();
            r.setIssueId(i.getId());
            r.setMoId(mo.getId());
            r.setFactoryId(mo.getFactoryId());
            r.setBatchId(i.getBatchId());
            r.setItemId(i.getItemId());
            r.setSentQty(i.getQty());
            r.setReceivedQty(l.receivedQty());
            r.setReceivedOn(receivedOn);
            r.setHasProblem(diff || l.hasProblem());
            r.setProblemNote(r.isHasProblem() ? note : null);
            r.setMethod(method);
            r.setReceiver(receiver);
            r.setCreatedBy(currentUser.usernameOrSystem());
            r.setCreatedAt(time.now());
            receipts.save(r);
            detail.add(no + "×" + plain(l.receivedQty()) + (r.isHasProblem() ? "（有差异：" + note + "）" : ""));
        }
        audit.log(method == FactoryRecordMethod.PORTAL ? "受托厂签收品牌供料" : "登记品牌供料线下签收", mo.getMoNo(),
                receivedOn + " 到货，签收人 " + receiver + "：" + String.join("，", detail));
    }

    /** 处理签收差异：少收的可以直接登记成这张单的损耗；其他情况写明核实结果。 */
    @Transactional
    @LocksFirst
    public void resolve(Long moId, Long receiptId, ResolveReq req, AppUser signer) {
        MfgOrder mo = orders.lockById(moId).orElseThrow(() -> BizException.notFound("委托单"));
        OemMaterialReceipt r = receipts.lockByIdAndMoId(receiptId, moId).orElseThrow(() -> BizException.notFound("签收记录"));
        if (!r.isHasProblem() || r.getResolvedAt() != null) {
            throw new BizException("这条签收" + (r.isHasProblem() ? "差异已经处理过" : "没有差异") + "，请刷新");
        }
        String note = req.note().trim();
        if (req.resolution() == MaterialResolution.LOSS) {
            if (!canRegisterLoss(r, mo)) {
                throw new BizException("只有实收少于发出、委托单还没完工、料进了受托厂寄存仓的，才能登记成损耗；其他情况选“核实说明”");
            }
            exceptions.registerLoss(moId, new OrderExceptionService.LossReq(r.getBatchId(), r.getSentQty().subtract(r.getReceivedQty()),
                    note, req.password()), signer);
        } else if (req.resolution() != MaterialResolution.EXPLAINED) {
            throw new BizException("签收差异只能登记损耗或写核实说明");
        }
        r.setResolution(req.resolution());
        r.setResolveNote(note);
        r.setResolvedBy(signer.getUsername());
        r.setResolvedAt(time.now());
        receipts.save(r);
        audit.log("处理品牌供料签收差异", mo.getMoNo(), batches.findById(r.getBatchId()).map(Batch::getBatchNo).orElse("") + "，发出 " + plain(r.getSentQty())
                + "，实收 " + plain(r.getReceivedQty()) + "，" + req.resolution().getLabel() + "，签批人 " + signer.getDisplayName(), note);
    }

    // ---------- 内部 ----------

    private static boolean canRegisterLoss(OemMaterialReceipt r, MfgOrder mo) {
        return r.getReceivedQty().compareTo(r.getSentQty()) < 0 && mo.getStatus() == MoStatus.ISSUED && mo.getOemWarehouseId() != null;
    }

    private List<ReceiptView> views(List<OemMaterialReceipt> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, MfgOrder> mm = orders.findAllById(list.stream().map(OemMaterialReceipt::getMoId).distinct().toList()).stream()
                .collect(Collectors.toMap(MfgOrder::getId, Function.identity()));
        Map<Long, Batch> bm = batchMap(list.stream().map(OemMaterialReceipt::getBatchId).toList());
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        return list.stream().map(r -> {
            MfgOrder m = mm.get(r.getMoId());
            Item i = im.get(r.getItemId());
            boolean open = r.isHasProblem() && r.getResolvedAt() == null;
            return new ReceiptView(r.getId(), m.getId(), m.getMoNo(), r.getFactoryId(), pm.get(r.getFactoryId()).getName(), bm.get(r.getBatchId()).getBatchNo(),
                    i.getCode(), i.getName(), i.getUnit(), r.getSentQty(), r.getReceivedQty(), r.getReceivedOn(), r.isHasProblem(), r.getProblemNote(),
                    r.getMethod().getLabel(), r.getReceiver(), r.getCreatedBy(), r.getCreatedAt(), open, open && canRegisterLoss(r, m),
                    r.getResolution(), r.getResolution() == null ? null : r.getResolution().getLabel(), r.getResolveNote(), r.getResolvedBy(), r.getResolvedAt());
        }).toList();
    }

    private Map<Long, Batch> batchMap(Collection<Long> ids) {
        return batches.findAllById(new LinkedHashSet<>(ids)).stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
