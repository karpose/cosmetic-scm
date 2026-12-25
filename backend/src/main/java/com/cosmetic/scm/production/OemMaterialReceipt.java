package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.FactoryRecordMethod;
import com.cosmetic.scm.domain.MaterialResolution;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 受托厂签收一条发料明细。只增不改；有差异的由质量部门处理一次。取消委托单会删掉发料明细，所以数量存快照。 */
@Entity
@Table(name = "oem_material_receipt")
@Getter
@Setter
@NoArgsConstructor
public class OemMaterialReceipt {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long issueId;

    private Long moId;

    private Long factoryId;

    private Long batchId;

    private Long itemId;

    private BigDecimal sentQty;

    private BigDecimal receivedQty;

    private LocalDate receivedOn;

    /** 数量不符，或数量相符但有破损、批号不符。 */
    private boolean hasProblem;

    private String problemNote;

    @Enumerated(EnumType.STRING)
    private FactoryRecordMethod method;

    private String receiver;

    private String createdBy;

    private LocalDateTime createdAt;

    @Enumerated(EnumType.STRING)
    private MaterialResolution resolution;

    private String resolveNote;

    private String resolvedBy;

    private LocalDateTime resolvedAt;
}
