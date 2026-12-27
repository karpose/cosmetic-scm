package com.cosmetic.scm.purchase;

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

import com.cosmetic.scm.domain.PoChangeStatus;

/** 采购单的一次变更：改数量、加行。要审批的批准后才写到采购单上。 */
@Entity
@Table(name = "po_change")
@Getter
@Setter
@NoArgsConstructor
public class PoChange {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long poId;

    @Enumerated(EnumType.STRING)
    private PoChangeStatus status;

    private String reason;
    private String requestedBy;
    private LocalDateTime requestedAt;

    /** 直接生效的为空。 */
    private String decidedBy;
    private LocalDateTime decidedAt;
    private String decisionNote;

    /** 生效后是第几版。 */
    private Integer revisionNo;

    /** 改期望到货日时记录改前改后，没改则均为空。 */
    private java.time.LocalDate oldExpectedDate;
    private java.time.LocalDate newExpectedDate;
}
