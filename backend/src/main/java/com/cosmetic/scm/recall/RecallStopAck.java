package com.cosmetic.scm.recall;

import java.time.LocalDateTime;

import com.cosmetic.scm.domain.StopNoticeMethod;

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

/** 召回停产通知到了受托厂的记录（V64）：受托厂在门户确认，或质量部门登记线下通知（V91）。每次召回每张委托单一条。 */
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

    /** 门户确认或登记线下通知的时间。 */
    private LocalDateTime ackedAt;

    @Enumerated(EnumType.STRING)
    private StopNoticeMethod method = StopNoticeMethod.PORTAL;

    /** 线下通知：受托厂接收通知的人。 */
    private String receiver;

    /** 线下通知的时间。 */
    private LocalDateTime notifiedAt;
}
