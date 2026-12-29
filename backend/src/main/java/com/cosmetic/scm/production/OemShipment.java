package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 委外成品发运通知单（ASN）：受托厂门户登记发货明细与物流温控，品牌方签收后入库。 */
@Entity
@Table(name = "oem_shipment")
@Getter
@Setter
@NoArgsConstructor
public class OemShipment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String shipNo;

    private Long moId;

    private Long factoryId;

    private String extBatchNo;

    private BigDecimal shipQty;

    private Integer cartonCount;

    private Integer palletCount;

    private String carrier;

    private String trackingNo;

    private String vehicleNo;

    private LocalDate shipDate;

    private LocalDate expectedArrival;

    private String tempCondition;

    private String note;

    /** IN_TRANSIT / RECEIVED / CANCELLED */
    private String status;

    private String shippedBy;

    private LocalDateTime shippedAt;

    private String receivedBy;

    private LocalDateTime receivedAt;

    private String receiveNote;
}
