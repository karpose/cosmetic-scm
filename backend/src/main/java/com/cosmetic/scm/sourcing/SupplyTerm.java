package com.cosmetic.scm.sourcing;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.rules.OrderLot;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 采购周期、起订量和订货倍数：供应商 × 物料，或生产方 × 成品（半成品）。三项都可以只登记一部分。 */
@Entity
@Table(name = "supply_term")
@Getter
@Setter
@NoArgsConstructor
public class SupplyTerm {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long partnerId;

    private Long itemId;

    /** 从下单到到货要几天，不含到货后的检验。 */
    private Integer leadDays;

    private BigDecimal minOrderQty;

    private BigDecimal orderMultiple;

    private String note;

    private String updatedBy;

    private LocalDateTime updatedAt;

    public OrderLot lot() {
        return new OrderLot(minOrderQty, orderMultiple);
    }
}
