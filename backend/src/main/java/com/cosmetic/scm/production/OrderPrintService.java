package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.domain.SpecStatus;
import com.cosmetic.scm.domain.rules.ContractCoverage;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.oemcontract.OemContractProductRepository;
import com.cosmetic.scm.oemcontract.OemContractRepository;
import com.cosmetic.scm.oemcontract.OemContractTerms;
import com.cosmetic.scm.quality.QualitySpecRepository;
import com.cosmetic.scm.security.FormulaAccess;
import com.cosmetic.scm.security.PriceAccess;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 发给受托厂的委托单打印稿。没批准和取消的不能打印，免得受托厂按没批准的单子备料。 */
@Service
@RequiredArgsConstructor
public class OrderPrintService {

    private final MfgOrderRepository orders;
    private final ProductionService production;
    private final QualitySpecRepository specs;
    private final OemContractRepository contracts;
    private final OemContractProductRepository contractProducts;
    private final MasterLookup lookup;

    public record PrintMaterial(String itemCode, String itemName, String supplyMode, BigDecimal requiredQty, String unit) {
    }

    /** materials 为空时看 materialsHidden：没有配方权限的不给用量。加工费只给有采购价格权限的岗位。 */
    public record PrintView(String moNo, int revisionNo, LocalDate orderDate, LocalDateTime revisedAt, LocalDate plannedDate,
                            String factoryName, String factoryContact, String factoryAddress, String licenseNo,
                            String fgCode, String fgName, BigDecimal netContent, String filingNo, BigDecimal plannedQty, String unit,
                            Integer formulaVersionNo, String specText, String contractNo, String createdBy, String approvedBy, LocalDateTime approvedAt,
                            List<PrintMaterial> materials, boolean materialsHidden,
                            BigDecimal processingUnitFee, BigDecimal processingTaxRate, BigDecimal processingAmount,
                            ProductionService.ReworkView rework,
                            com.cosmetic.scm.domain.MoStage stage, String stageLabel, String productName, Integer shelfDays, Integer shelfMonths, com.cosmetic.scm.domain.ShelfFrom shelfFrom) {
    }

    @Transactional(readOnly = true)
    public PrintView print(Long moId) {
        MfgOrder mo = orders.findById(moId).orElseThrow(() -> BizException.notFound("委托单"));
        if (mo.getMoType() != MoType.OEM) {
            throw new BizException(mo.getMoNo() + " 是自产工单，请打印批生产记录");
        }
        if (mo.getStatus() == MoStatus.CANCELLED) {
            throw new BizException(mo.getMoNo() + " 已取消，不能打印");
        }
        if (mo.getApprovalStatus() == PoApproval.PENDING) {
            throw new BizException(mo.getMoNo() + " 还没审批，批准后才能打印");
        }
        ProductionService.MoDetail d = production.detail(moId);
        Partner f = lookup.partner(mo.getFactoryId());
        Item fg = lookup.item(mo.getFgItemId());
        boolean hidden = FormulaAccess.hidden();
        boolean price = PriceAccess.allowed();
        BigDecimal fee = price ? mo.getProcessingUnitFee() : null;
        String contract = OemContractTerms.covering(contracts, contractProducts, f.getId(), mo.getProductId(), mo.getStage(), mo.getCreatedAt())
                .map(ContractCoverage.Term::id).flatMap(contracts::findById).map(c -> c.getContractNo()).orElse(null);
        return new PrintView(mo.getMoNo(), mo.getRevisionNo(), mo.getCreatedAt().toLocalDate(), mo.getRevisedAt(), mo.getPlannedDate(),
                f.getName(), f.getContact(), f.getAddress(), f.getLicenseNo(), fg.getCode(), fg.getName(), fg.getNetG(), lookup.item(mo.getProductId()).getFilingNo(),
                mo.getPlannedQty(), fg.getUnit(), d.formulaVersionNo(),
                specs.findByItemIdInAndStatusIn(List.of(fg.getId()), List.of(SpecStatus.EFFECTIVE)).stream().findFirst()
                        .map(s -> s.getSpecNo() + " 第 " + s.getVersionNo() + " 版").orElse(null),
                contract, mo.getCreatedBy(), mo.getApprovedBy(), mo.getApprovedAt(),
                hidden ? List.of() : d.requirements().stream().map(r -> new PrintMaterial(r.itemCode(), r.itemName(), r.supplyLabel(), r.requiredQty(), r.unit())).toList(),
                hidden, fee, fee == null ? null : mo.getProcessingTaxRate(),
                fee == null ? null : fee.multiply(mo.getPlannedQty()).setScale(2, RoundingMode.HALF_UP), d.mo().rework(), mo.getStage(), mo.getStage().getLabel(), lookup.item(mo.getProductId()).getName(), fg.getShelfDays(), fg.getShelfMonths(), d.mo().shelfFrom());
    }
}
