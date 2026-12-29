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

/** 受托厂门户发起的寄存仓余料/废料退回或就地销毁申请。 */
@Entity
@Table(name = "oem_disposal_request")
@Getter
@Setter
@NoArgsConstructor
public class OemDisposalRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String requestNo;

    private Long factoryId;

    private Long warehouseId;

    /** RETURN / DESTROY */
    private String kind;

    private Long batchId;

    private BigDecimal qty;

    private String reason;

    private String methodNote;

    /** PENDING / APPROVED / REJECTED */
    private String status;

    private String requestedBy;

    private LocalDateTime requestedAt;

    private String reviewedBy;

    private LocalDateTime reviewedAt;

    private String reviewNote;
}
