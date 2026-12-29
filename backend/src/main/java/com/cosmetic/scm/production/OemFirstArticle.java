package com.cosmetic.scm.production;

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

/** 委外产前首件确认记录（受托厂门户提交，品牌方 QA/QSO 审核放行）。 */
@Entity
@Table(name = "oem_first_article")
@Getter
@Setter
@NoArgsConstructor
public class OemFirstArticle {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String checkNo;

    private Long moId;

    private Long factoryId;

    private BigDecimal sampleQty;

    private boolean packagingOk;

    private boolean codingOk;

    private boolean netContentOk;

    private boolean sealingOk;

    private boolean appearanceOk;

    private String note;

    /** PENDING / APPROVED / REJECTED */
    private String status;

    private String submittedBy;

    private LocalDateTime submittedAt;

    private String reviewedBy;

    private LocalDateTime reviewedAt;

    private String reviewNote;
}
