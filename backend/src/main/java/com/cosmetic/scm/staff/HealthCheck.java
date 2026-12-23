package com.cosmetic.scm.staff;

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

/** 一次健康检查。只记结论，不记病名；登记后不能改，只能作废。 */
@Entity
@Table(name = "staff_health_check")
@Getter
@Setter
@NoArgsConstructor
public class HealthCheck {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long staffId;

    private LocalDate checkedOn;

    private LocalDate validUntil;

    private String institution;

    private String certNo;

    /** 结论：可以直接从事化妆品生产活动。 */
    private boolean fit;

    /** 结论为不宜时怎么安排（调离岗位等）。 */
    private String handling;

    private String createdBy;

    private LocalDateTime createdAt;

    /** 人员 id/检查日期，作废后置空。 */
    private String dupKey;

    private String voidReason;

    private String voidedBy;

    private LocalDateTime voidedAt;
}
