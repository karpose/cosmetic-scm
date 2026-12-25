package com.cosmetic.scm.oemcontract;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 合同覆盖的成品。 */
@Entity
@Table(name = "oem_contract_product")
@Getter
@Setter
@NoArgsConstructor
public class OemContractProduct {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long contractId;

    private Long fgItemId;

    /** 委托哪些工序：分段委托的要写明（检查要点委托生产版第 7 项）。 */
    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    private com.cosmetic.scm.domain.MoStage stage = com.cosmetic.scm.domain.MoStage.WHOLE;

    public OemContractProduct(Long contractId, Long fgItemId, com.cosmetic.scm.domain.MoStage stage) {
        this.contractId = contractId;
        this.fgItemId = fgItemId;
        this.stage = stage;
    }
}
