package com.cosmetic.scm.storage;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.cosmetic.scm.domain.StockCheckResult;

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

/** 在库检查里的一个成品批次，数量和有效期是检查时的快照。 */
@Entity
@Table(name = "stock_check_line")
@Getter
@Setter
@NoArgsConstructor
public class StockCheckLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long checkId;

    private Long batchId;

    private BigDecimal qty;

    private LocalDate expDate;

    @Enumerated(EnumType.STRING)
    private StockCheckResult result;

    private String note;

    private Long deviationId;
}
