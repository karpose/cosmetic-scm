package com.cosmetic.scm.keymaterial;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.RetainStatus;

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

/** 一批关键原料的留样，数量从库存扣。和成品留样（retain_sample）分开：原料按重量留，也没有定期观察和地点报告的要求。 */
@Entity
@Table(name = "raw_sample")
@Getter
@Setter
@NoArgsConstructor
public class RawSample {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String sampleNo;

    private Long batchId;

    /** 有效记录写批次 id，作废的为空。 */
    private Long dupKey;

    private Long entryId;

    private BigDecimal qty;

    private BigDecimal remainingQty;

    /** 从哪个仓扣的，作废时退回这个仓。 */
    private Long warehouseId;

    private String location;

    private String makerName;

    private String spec;

    private String storageReq;

    private int keepMonths;

    private LocalDate retainUntil;

    @Enumerated(EnumType.STRING)
    private RetainStatus status;

    private String createdBy;

    private LocalDateTime createdAt;

    private String voidedBy;

    private LocalDateTime voidedAt;

    private String voidReason;
}
