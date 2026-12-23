package com.cosmetic.scm.qms;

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

/** 质量安全负责人对各部门落实质量安全责任制的一次评估（主体责任规定第十二条）。提交后内容不能改，写错的作废。 */
@Entity
@Table(name = "dept_assessment")
@Getter
@Setter
@NoArgsConstructor
public class DeptAssessment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String assessNo;

    private Long appointmentId;

    private String qsoName;

    private LocalDate periodFrom;

    private LocalDate periodTo;

    private LocalDate assessedOn;

    private String summary;

    private String submittedBy;

    private LocalDateTime submittedAt;

    private LocalDate receivedOn;

    private String receiverTitle;

    private String receiverName;

    private String receiverOpinion;

    private Boolean receiptOnline;

    private String receivedBy;

    private LocalDateTime receivedAt;

    private String voidReason;

    private String voidedBy;

    private LocalDateTime voidedAt;
}
