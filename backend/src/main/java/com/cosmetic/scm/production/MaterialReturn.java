package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.time.LocalDateTime;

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

import com.cosmetic.scm.domain.MaterialReturnStatus;

/** 自产余料退库申请：料离开过仓库，质量部门确认包装和贮存没有问题后才回到可用库存。 */
@Entity
@Table(name = "material_return")
@Getter
@Setter
@NoArgsConstructor
public class MaterialReturn {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long moId;

    private Long batchId;

    private Long warehouseId;

    private Long itemId;

    private BigDecimal qty;

    private String reason;

    @Enumerated(EnumType.STRING)
    private MaterialReturnStatus status;

    private String requestedBy;

    private LocalDateTime requestedAt;

    private String decidedBy;

    private LocalDateTime decidedAt;

    private String decideNote;
}
