package com.cosmetic.scm.oemportal;

import java.math.BigDecimal;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 申报里品牌供料的余料：完工后留在寄存仓的批次和数量。 */
@Entity
@Table(name = "oem_report_leftover")
@Getter
@Setter
@NoArgsConstructor
public class OemReportLeftover {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long reportId;

    private Long batchId;

    private BigDecimal qty;
}
