package com.cosmetic.scm.sourcing;

import java.math.BigDecimal;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 采购申请行转入询价行的关联，定标生成采购单时自动回写采购申请关联。 */
@Entity
@Table(name = "rfq_request_link")
@Getter
@Setter
@NoArgsConstructor
public class RfqRequestLink {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long rfqId;

    private Long rfqLineId;

    private Long requestLineId;

    private BigDecimal qty;
}
