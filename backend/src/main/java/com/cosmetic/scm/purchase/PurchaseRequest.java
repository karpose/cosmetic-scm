package com.cosmetic.scm.purchase;

import java.time.LocalDate;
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

import com.cosmetic.scm.domain.RequestStatus;

/** 采购申请：部门提出要买什么料，采购批准后转成采购单。 */
@Entity
@Table(name = "purchase_request")
@Getter
@Setter
@NoArgsConstructor
public class PurchaseRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String requestNo;

    /** 为哪张生产单或委托单备料，选填，只作说明。 */
    private Long moId;

    private LocalDate neededBy;
    private String reason;

    @Enumerated(EnumType.STRING)
    private RequestStatus status;

    private String requestedBy;
    private LocalDateTime requestedAt;

    /** 最近一次批准或退回。 */
    private String decidedBy;
    private LocalDateTime decidedAt;
    private String decisionNote;

    private String closedBy;
    private LocalDateTime closedAt;
    private String closeReason;

    private LocalDateTime doneAt;
}
