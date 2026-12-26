package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.MaterialReturnStatus;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.InventoryService;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.security.AppUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 自产余料退库的质量确认：确认包装完好、没有混淆和污染的才回到可用库存，不能退的留在单子上算耗用。
 * 申请在 {@link ProductionService#returnMaterial}。没处理完的不能做完工后清场，也就不能完工入库。
 */
@Service
@RequiredArgsConstructor
public class MaterialReturnService {

    private final MfgOrderRepository orders;
    private final MaterialReturnRepository returns;
    private final MfgIssueRepository issues;
    private final ProductionService production;
    private final InventoryService inventory;
    private final BatchRepository batches;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;

    /** accept 为 false 是不能退回，要写原因。 */
    public record DecideReq(boolean accept, @Size(max = 300) String note, @NotBlank(message = "请输入签批密码") String password) {
    }

    public record ReturnView(Long id, Long moId, String moNo, String itemCode, String itemName, String unit, String batchNo, String warehouseName, BigDecimal qty,
                             String reason, MaterialReturnStatus status, String statusLabel, String requestedBy, LocalDateTime requestedAt,
                             String decidedBy, LocalDateTime decidedAt, String decideNote) {
    }

    /** 等确认的，最早的在前。 */
    @Transactional(readOnly = true)
    public List<ReturnView> pending() {
        List<MaterialReturn> list = returns.findByStatusOrderById(MaterialReturnStatus.PENDING);
        Map<Long, MfgOrder> mos = orders.findAllById(list.stream().map(MaterialReturn::getMoId).distinct().toList()).stream()
                .collect(Collectors.toMap(MfgOrder::getId, m -> m));
        Map<Long, Batch> bm = batches.findAllById(list.stream().map(MaterialReturn::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, b -> b));
        return list.stream().map(r -> view(r, mos.get(r.getMoId()), lookup.item(r.getItemId()), bm.get(r.getBatchId()), lookup.warehouse(r.getWarehouseId()))).toList();
    }

    @Transactional
    @LocksFirst
    public void decide(Long moId, Long returnId, DecideReq req, AppUser signer) {
        MfgOrder mo = orders.lockById(moId).orElseThrow(() -> BizException.notFound("生产单"));
        MaterialReturn r = returns.lockByIdAndMoId(returnId, moId).orElseThrow(() -> BizException.notFound("退库申请"));
        if (r.getStatus() != MaterialReturnStatus.PENDING) {
            throw new BizException("这条退库申请当前为" + r.getStatus().getLabel() + "，不用再处理");
        }
        if (mo.getStatus() != MoStatus.ISSUED) {
            throw new BizException(mo.getMoNo() + " 当前状态为" + mo.getStatus().getLabel() + "，不能退库");
        }
        String note = req.note() == null || req.note().isBlank() ? null : req.note().trim();
        if (!req.accept() && note == null) {
            throw new BizException("请填写为什么不能退回、实物怎么处理");
        }
        if (signer.getUsername().equals(r.getRequestedBy())) {
            throw new BizException("余料退库要由申请人以外的质量人员确认");
        }
        Batch b = inventory.batch(r.getBatchId());
        if (req.accept()) {
            BigDecimal net = issues.findByMoIdOrderByIdAsc(moId).stream()
                    .filter(i -> i.getBatchId().equals(r.getBatchId()) && i.getWarehouseId().equals(r.getWarehouseId()))
                    .map(MfgIssue::getQty).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (r.getQty().compareTo(net) > 0) {
                throw new BizException("退库数量超过这张单现在的净发料 " + net.stripTrailingZeros().toPlainString());
            }
            production.backToStock(mo, b, r.getWarehouseId(), r.getItemId(), r.getQty(), r.getReason());
        }
        r.setStatus(req.accept() ? MaterialReturnStatus.ACCEPTED : MaterialReturnStatus.REJECTED);
        r.setDecidedBy(signer.getUsername());
        r.setDecidedAt(time.now());
        r.setDecideNote(note);
        returns.save(r);
        audit.log(req.accept() ? "确认余料退库" : "余料不能退库", mo.getMoNo(), lookup.item(r.getItemId()).getName() + " " + b.getBatchNo() + "×"
                + r.getQty().stripTrailingZeros().toPlainString() + (req.accept() ? " 退回 " + lookup.warehouse(r.getWarehouseId()).getName() : "，仍算这张单的耗用")
                + "，申请人 " + r.getRequestedBy() + "，签批人 " + signer.getDisplayName(), note == null ? r.getReason() : note);
    }

    static ReturnView view(MaterialReturn r, MfgOrder mo, Item item, Batch b, Warehouse w) {
        return new ReturnView(r.getId(), r.getMoId(), mo.getMoNo(), item.getCode(), item.getName(), item.getUnit(), b.getBatchNo(), w.getName(), r.getQty(),
                r.getReason(), r.getStatus(), r.getStatus().getLabel(), r.getRequestedBy(), r.getRequestedAt(), r.getDecidedBy(), r.getDecidedAt(), r.getDecideNote());
    }
}
