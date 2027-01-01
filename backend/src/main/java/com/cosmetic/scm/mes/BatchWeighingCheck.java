package com.cosmetic.scm.mes;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 车间称量配料双人复核记录（GMP 称量复核）：记录每批发料的实际称量值、称量人及独立复核人。 */
@Entity
@Table(name = "batch_weighing_check")
@Getter
@Setter
@NoArgsConstructor
public class BatchWeighingCheck {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long moId;

    private Long itemId;

    private Long batchId;

    private BigDecimal theoreticalQty;

    private BigDecimal actualQty;

    private String unit;

    private String weighedBy;

    private LocalDateTime weighedAt;

    private String verifiedBy;

    private LocalDateTime verifiedAt;

    private String note;
}
