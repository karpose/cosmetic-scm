package com.cosmetic.scm.settlement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ChargeKind;
import com.cosmetic.scm.domain.ChargeStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.production.MfgIssue;
import com.cosmetic.scm.production.MfgIssueRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.production.MoOutput;
import com.cosmetic.scm.production.MoOutputRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;
import com.cosmetic.scm.security.UserRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 向受托厂扣款：采购登记，受托厂在门户确认（没有门户账号的凭书面确认登记），确认后在下一张委外对账单里扣。
 * 冲减加工费的，退货冲减和扣款合计不能超过这批结算过的加工费。
 */
@Service
@RequiredArgsConstructor
public class OemChargeService {

    private final OemChargeRepository charges;
    private final SupplierStatementRepository statements;
    private final FgBilling billing;
    private final SettlementService settlement;
    private final MfgOrderRepository orders;
    private final MoOutputRepository outputs;
    private final MfgIssueRepository issues;
    private final BatchRepository batches;
    private final PartnerRepository partners;
    private final UserRepository users;
    private final MasterLookup lookup;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record CreateReq(@NotNull(message = "请选择受托厂") Long factoryId,
                            @NotNull(message = "请选择委托单") Long moId,
                            Long batchId,
                            @NotNull(message = "请选择扣款种类") ChargeKind kind,
                            @NotNull(message = "请填写扣款金额") @Positive(message = "扣款金额要大于 0")
                            @Digits(integer = 14, fraction = 2, message = "扣款金额最多 2 位小数") BigDecimal amount,
                            @DecimalMin(value = "0", message = "税率不能为负") @DecimalMax(value = "100", message = "税率不能超过 100")
                            @Digits(integer = 3, fraction = 2, message = "税率最多 2 位小数") BigDecimal taxRate,
                            @NotBlank(message = "请写明扣款原因") @Size(max = 300) String reason) {
    }

    public record DisputeReq(@NotBlank(message = "请写明异议内容") @Size(max = 300) String note) {
    }

    public record OfflineReq(@NotNull(message = "请选择确认日期") LocalDate confirmedOn,
                             @NotBlank(message = "请填写书面确认的凭证号") @Size(max = 100) String reference,
                             @NotBlank(message = "请输入签批密码") String password) {
    }

    /** 已确认的要另一个人输入密码，没确认的不用。 */
    public record CancelReq(@NotBlank(message = "请填写作废原因") @Size(max = 300) String reason, String password) {
    }

    public record ChargeView(Long id, String chargeNo, Long factoryId, String factoryName, Long moId, String moNo, String fgName, String batchNo, String extBatchNo,
                             ChargeKind kind, String kindLabel, BigDecimal amount, BigDecimal taxRate, String reason,
                             ChargeStatus status, String statusLabel, String disputeNote, String confirmedBy, LocalDateTime confirmedAt,
                             LocalDate confirmedOn, String confirmReference, String statementNo, boolean offlineConfirmAllowed,
                             String createdBy, LocalDateTime createdAt, String cancelledBy, String cancelReason) {
    }

    /** remaining：这批结算过的加工费还能冲减多少，没结算过的为空。 */
    public record BatchBasis(Long batchId, String batchNo, String statusLabel, BigDecimal billedAmount, BigDecimal remaining, BigDecimal taxRate) {
    }

    /** 登记扣款时的参考：各批加工费、按标准成本算的品牌供料成本和超耗。 */
    public record Basis(Long moId, String moNo, String fgName, String statusLabel, List<BatchBasis> batches, BigDecimal materialCost, int costMissing, BigDecimal overuseCost) {
    }

    @Transactional(readOnly = true)
    public List<ChargeView> list() {
        return views(charges.findTop300ByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<ChargeView> listAll() {
        return views(charges.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public Basis basis(Long moId) {
        MfgOrder mo = orders.findById(moId).filter(m -> m.getMoType() == MoType.OEM).orElseThrow(() -> BizException.notFound("委托单"));
        List<Batch> made = batches.findAllById(outputs.findByMoIdOrderBySeqNo(moId).stream().map(MoOutput::getBatchId).toList());
        Map<Long, SupplierStatementLine> origins = billing.origins(made);
        Map<Long, Item> items = lookup.itemMap();
        BigDecimal cost = BigDecimal.ZERO;
        int missing = 0;
        Map<Long, BigDecimal> net = issues.findByMoId(moId).stream().filter(i -> items.get(i.getItemId()).getItemType() != ItemType.FG)
                .collect(Collectors.groupingBy(MfgIssue::getItemId, Collectors.reducing(BigDecimal.ZERO, MfgIssue::getQty, BigDecimal::add)));
        for (Map.Entry<Long, BigDecimal> e : net.entrySet()) {
            BigDecimal unit = items.get(e.getKey()).getStdCost();
            if (e.getValue().signum() > 0 && unit == null) {
                missing++;
            } else if (e.getValue().signum() > 0) {
                cost = cost.add(unit.multiply(e.getValue()));
            }
        }
        BigDecimal overuse = settlement.overuses(List.of(moId)).stream().map(SettlementService.OemOveruseHint::overuseAmount).filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Basis(mo.getId(), mo.getMoNo(), items.get(mo.getFgItemId()).getName(), mo.getStatus().getLabel(), made.stream().map(b -> {
            SupplierStatementLine l = origins.get(b.getId());
            return new BatchBasis(b.getId(), b.getBatchNo(), b.getStatus().getLabel(), l == null ? null : l.getAmount(), l == null ? null : billing.remaining(l), l == null ? null : l.getTaxRate());
        }).toList(), cost.setScale(2, RoundingMode.HALF_UP), missing, overuse.setScale(2, RoundingMode.HALF_UP));
    }

    /** 先锁受托厂：还能冲减多少是算出来的，和生成对账单、同时登记的另一笔扣款都互斥。必须是事务第一句。 */
    @Transactional
    @LocksFirst
    public ChargeView create(CreateReq req) {
        Partner f = partners.lockById(req.factoryId()).orElseThrow(() -> BizException.notFound("受托厂"));
        MfgOrder mo = orders.findById(req.moId()).filter(m -> m.getMoType() == MoType.OEM && f.getId().equals(m.getFactoryId()))
                .orElseThrow(() -> new BizException("委托单不是 " + f.getName() + " 的，请重新选择"));
        if (mo.getStatus() == MoStatus.CANCELLED || mo.getStatus() == MoStatus.PLANNED) {
            throw new BizException(mo.getMoNo() + " 还没发料或已取消，没有可扣的");
        }
        Batch b = null;
        if (req.batchId() != null) {
            b = batches.findById(req.batchId()).filter(x -> mo.getMoNo().equals(x.getSourceNo())).orElseThrow(() -> new BizException("批次不是 " + mo.getMoNo() + " 做出来的，请重新选择"));
        }
        BigDecimal rate = req.taxRate() == null ? BigDecimal.ZERO : req.taxRate();
        if (req.kind() == ChargeKind.FEE) {
            if (b == null) {
                throw new BizException("冲减加工费要选成品批次");
            }
            SupplierStatementLine origin = billing.origins(List.of(b)).get(b.getId());
            if (origin == null) {
                throw new BizException("批次 " + b.getBatchNo() + " 还没结算过加工费，不用冲减：不合格的不会结算，合格要少付的请改委托单的加工费");
            }
            BigDecimal left = billing.remaining(origin);
            if (req.amount().compareTo(left) > 0) {
                throw new BizException("批次 " + b.getBatchNo() + " 结算过加工费 " + origin.getAmount().toPlainString() + "，还能冲减 " + left.toPlainString()
                        + "（已减去退货冲减和其他扣款）。超出的是赔偿，请另登一笔物料损失或其他");
            }
            rate = origin.getTaxRate() == null ? BigDecimal.ZERO : origin.getTaxRate();
        }
        OemCharge c = new OemCharge();
        c.setChargeNo(docNo.next("OC", time.today()));
        c.setFactoryId(f.getId());
        c.setMoId(mo.getId());
        c.setBatchId(b == null ? null : b.getId());
        c.setKind(req.kind());
        c.setAmount(req.amount());
        c.setTaxRate(rate);
        c.setReason(req.reason().trim());
        c.setStatus(ChargeStatus.PENDING);
        c.setCreatedBy(currentUser.usernameOrSystem());
        c.setCreatedAt(time.now());
        charges.save(c);
        audit.logMoney("登记受托厂扣款", c.getChargeNo(), describe(c, f, mo), c.getReason());
        return view(c);
    }

    @Transactional
    @LocksFirst
    public ChargeView offlineConfirm(Long id, OfflineReq req) {
        OemCharge c = charges.lockById(id).orElseThrow(() -> BizException.notFound("扣款"));
        requireOpen(c);
        if (!withPortal(List.of(c.getFactoryId())).isEmpty()) {
            throw new BizException("受托厂有启用的门户账号，请由受托厂在门户确认");
        }
        if (req.confirmedOn().isAfter(time.today()) || req.confirmedOn().isBefore(c.getCreatedAt().toLocalDate())) {
            throw new BizException("确认日期要在登记扣款那天（" + c.getCreatedAt().toLocalDate() + "）到今天之间");
        }
        AppUser signer = signature.verify(req.password());
        c.setConfirmedOn(req.confirmedOn());
        c.setConfirmReference(req.reference().trim());
        return confirmed(c, signer.getUsername(), "登记受托厂书面确认扣款", "，凭证 " + c.getConfirmReference());
    }

    /** 作废：没确认的登记人可以作废；已确认、还没进对账单的，要另一个人验密。 */
    @Transactional
    @LocksFirst
    public ChargeView cancel(Long id, CancelReq req) {
        OemCharge c = charges.lockById(id).orElseThrow(() -> BizException.notFound("扣款"));
        if (c.getStatus() == ChargeStatus.CANCELLED) {
            throw new BizException(c.getChargeNo() + " 已作废");
        }
        String by = currentUser.usernameOrSystem();
        if (c.getStatus() == ChargeStatus.CONFIRMED) {
            if (c.getStatementId() != null) {
                throw new BizException(c.getChargeNo() + " 已经扣在对账单里，要作废请先作废对账单");
            }
            if (req.password() == null || req.password().isBlank()) {
                throw new BizException("受托厂已经确认，作废要输入签批密码");
            }
            by = signature.verify(req.password()).getUsername();
            if (by.equals(c.getCreatedBy())) {
                throw new BizException("受托厂已经确认的扣款，登记人不能自己作废，请由另一位采购或财务作废");
            }
        }
        c.setStatus(ChargeStatus.CANCELLED);
        c.setCancelledBy(by);
        c.setCancelledAt(time.now());
        c.setCancelReason(req.reason().trim());
        charges.save(c);
        audit.logMoney("作废受托厂扣款", c.getChargeNo(), describe(c), c.getCancelReason());
        return view(c);
    }

    // ---------- 受托厂门户 ----------

    @Transactional(readOnly = true)
    public List<ChargeView> mine() {
        return views(charges.findByFactoryIdAndStatusNotOrderByIdDesc(currentUser.portalPartnerId(), ChargeStatus.CANCELLED)).stream().map(OemChargeService::forFactory).toList();
    }

    @Transactional
    @LocksFirst
    public ChargeView confirm(Long id) {
        OemCharge c = mineLocked(id);
        requireOpen(c);
        return forFactory(confirmed(c, currentUser.usernameOrSystem(), "受托厂确认扣款", ""));
    }

    @Transactional
    @LocksFirst
    public ChargeView dispute(Long id, DisputeReq req) {
        OemCharge c = mineLocked(id);
        requireOpen(c);
        c.setStatus(ChargeStatus.DISPUTED);
        c.setDisputeNote(req.note().trim());
        charges.save(c);
        audit.logMoney("受托厂对扣款提出异议", c.getChargeNo(), describe(c), c.getDisputeNote());
        return forFactory(view(c));
    }

    private OemCharge mineLocked(Long id) {
        return charges.lockById(id).filter(c -> c.getFactoryId().equals(currentUser.portalPartnerId()) && c.getStatus() != ChargeStatus.CANCELLED)
                .orElseThrow(() -> BizException.notFound("扣款"));
    }

    /** 门户不显示品牌方的登记人。 */
    private static ChargeView forFactory(ChargeView v) {
        return new ChargeView(v.id(), v.chargeNo(), v.factoryId(), v.factoryName(), v.moId(), v.moNo(), v.fgName(), v.batchNo(), v.extBatchNo(), v.kind(), v.kindLabel(),
                v.amount(), v.taxRate(), v.reason(), v.status(), v.statusLabel(), v.disputeNote(), v.confirmedBy(), v.confirmedAt(), v.confirmedOn(), v.confirmReference(),
                v.statementNo(), false, null, v.createdAt(), null, null);
    }

    // ---------- 内部 ----------

    private static void requireOpen(OemCharge c) {
        if (c.getStatus() != ChargeStatus.PENDING && c.getStatus() != ChargeStatus.DISPUTED) {
            throw new BizException(c.getChargeNo() + " " + c.getStatus().getLabel() + "，请刷新后再看");
        }
    }

    private ChargeView confirmed(OemCharge c, String by, String action, String extra) {
        c.setStatus(ChargeStatus.CONFIRMED);
        c.setConfirmedBy(by);
        c.setConfirmedAt(time.now());
        charges.save(c);
        audit.logMoney(action, c.getChargeNo(), describe(c) + extra);
        return view(c);
    }

    private String describe(OemCharge c) {
        return describe(c, lookup.partner(c.getFactoryId()), orders.findById(c.getMoId()).orElseThrow());
    }

    private static String describe(OemCharge c, Partner f, MfgOrder mo) {
        return f.getName() + "，" + mo.getMoNo() + "，" + c.getKind().getLabel() + " " + c.getAmount().toPlainString();
    }

    private Set<Long> withPortal(Collection<Long> factoryIds) {
        return factoryIds.isEmpty() ? Set.of() : Set.copyOf(users.partnersWithEnabledPortalRole(Role.OEM_PORTAL, factoryIds));
    }

    private ChargeView view(OemCharge c) {
        return views(List.of(c)).get(0);
    }

    private List<ChargeView> views(List<OemCharge> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, MfgOrder> mos = orders.findAllById(list.stream().map(OemCharge::getMoId).distinct().toList()).stream().collect(Collectors.toMap(MfgOrder::getId, Function.identity()));
        Map<Long, Batch> bm = batches.findAllById(list.stream().map(OemCharge::getBatchId).filter(Objects::nonNull).distinct().toList()).stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, String> nos = statements.findAllById(list.stream().map(OemCharge::getStatementId).filter(Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(SupplierStatement::getId, SupplierStatement::getStatementNo));
        Set<Long> withPortal = withPortal(list.stream().map(OemCharge::getFactoryId).distinct().toList());
        Map<Long, Item> items = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        return list.stream().map(c -> {
            MfgOrder mo = mos.get(c.getMoId());
            Batch b = c.getBatchId() == null ? null : bm.get(c.getBatchId());
            boolean open = c.getStatus() == ChargeStatus.PENDING || c.getStatus() == ChargeStatus.DISPUTED;
            return new ChargeView(c.getId(), c.getChargeNo(), c.getFactoryId(), pm.get(c.getFactoryId()).getName(), mo.getId(), mo.getMoNo(), items.get(mo.getFgItemId()).getName(),
                    b == null ? null : b.getBatchNo(), b == null ? null : b.getExtBatchNo(), c.getKind(), c.getKind().getLabel(), c.getAmount(), c.getTaxRate(), c.getReason(),
                    c.getStatus(), c.getStatus().getLabel(), c.getDisputeNote(), c.getConfirmedBy(), c.getConfirmedAt(), c.getConfirmedOn(), c.getConfirmReference(),
                    c.getStatementId() == null ? null : nos.get(c.getStatementId()), open && !withPortal.contains(c.getFactoryId()),
                    c.getCreatedBy(), c.getCreatedAt(), c.getCancelledBy(), c.getCancelReason());
        }).toList();
    }
}
