package com.cosmetic.scm.supplierreturn;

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

/** 供应商换来的一批货，顶替哪张退供单。只增不改。 */
@Entity
@Table(name = "supplier_replacement")
@Getter
@Setter
@NoArgsConstructor
public class SupplierReplacement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long returnId;

    private Long batchId;

    private BigDecimal qty;

    private String receivedBy;

    private LocalDateTime receivedAt;
}
