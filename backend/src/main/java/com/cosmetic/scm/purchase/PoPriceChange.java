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

import com.cosmetic.scm.domain.PriceChangeStatus;

/** 采购单改价申请：改后的单价高于定标价或协议价时，另一个人签批后才写到采购单上。 */
@Entity
@Table(name = "po_price_change")
@Getter
@Setter
@NoArgsConstructor
public class PoPriceChange {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long poId;

    @Enumerated(EnumType.STRING)
    private PriceChangeStatus status;

    private String reason;
    private String requestedBy;
    private LocalDateTime requestedAt;
    private String decidedBy;
    private LocalDateTime decidedAt;
    private String decisionNote;
}
