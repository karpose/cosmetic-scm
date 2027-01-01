package com.cosmetic.scm.storage;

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

/** 一个仓库的一次在库成品检查（检查要点委托生产版第 20 项）。只增不改，录错的作废（保留）。 */
@Entity
@Table(name = "stock_check")
@Getter
@Setter
@NoArgsConstructor
public class StockCheck {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String checkNo;

    private Long warehouseId;

    private LocalDate checkedOn;

    private String note;

    private String dupKey;

    private boolean voided;

    private String voidReason;

    private String voidedBy;

    private LocalDateTime voidedAt;

    private String createdBy;

    private LocalDateTime createdAt;

    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    private com.cosmetic.scm.domain.StockCheckScope scope = com.cosmetic.scm.domain.StockCheckScope.FG;
}
