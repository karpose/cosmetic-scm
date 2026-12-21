package com.cosmetic.scm.recall;

import java.time.LocalDateTime;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 受托厂在门户确认收到召回停产通知（V64）。每次召回每张委托单一条。 */
@Entity
@Table(name = "recall_stop_ack")
@Getter
@Setter
@NoArgsConstructor
public class RecallStopAck {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long recallId;

    private Long moId;

    private Long factoryId;

    private String note;

    private String ackedBy;

    private LocalDateTime ackedAt;
}
