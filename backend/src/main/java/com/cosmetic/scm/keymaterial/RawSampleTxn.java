package com.cosmetic.scm.keymaterial;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.RetainTxnType;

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

/** 原料留样的领用和销毁，只增不改。 */
@Entity
@Table(name = "raw_sample_txn")
@Getter
@Setter
@NoArgsConstructor
public class RawSampleTxn {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long sampleId;

    @Enumerated(EnumType.STRING)
    private RetainTxnType txnType;

    private BigDecimal qty;

    private String reason;

    private String doneBy;

    private LocalDateTime doneAt;
}
