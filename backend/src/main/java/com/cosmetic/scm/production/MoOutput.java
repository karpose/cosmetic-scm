package com.cosmetic.scm.production;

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

/** 生产单的一次完工入库。委托单可以分几批完工，每次一行、一个成品批次；只增不改。 */
@Entity
@Table(name = "mo_output")
@Getter
@Setter
@NoArgsConstructor
public class MoOutput {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long moId;

    private int seqNo;

    private Long batchId;

    private BigDecimal actualQty;

    private BigDecimal receivedQty;

    private String receivedNote;

    private String mfgDateNote;

    /** 返工日期：返工批次的生产日期沿用原批次，这一天另外记。 */
    private java.time.LocalDate reworkDate;

    private String createdBy;

    private LocalDateTime createdAt;
}
