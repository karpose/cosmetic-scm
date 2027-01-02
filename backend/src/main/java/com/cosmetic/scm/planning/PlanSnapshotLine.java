package com.cosmetic.scm.planning;

import java.math.BigDecimal;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 计划快照行：记录每个成品在快照时刻的建议量与人工确认计划量。 */
@Entity
@Table(name = "plan_snapshot_line")
@Getter
@Setter
@NoArgsConstructor
public class PlanSnapshotLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long snapshotId;

    private Long itemId;

    private String itemCode;

    private String itemName;

    private BigDecimal dailyDemand;

    private BigDecimal availableQty;

    private BigDecimal wipQty;

    private BigDecimal reorderPoint;

    private BigDecimal suggestedQty;

    private BigDecimal plannedQty;

    private Long factoryId;
}
