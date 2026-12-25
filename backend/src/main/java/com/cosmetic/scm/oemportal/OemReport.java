package com.cosmetic.scm.oemportal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.OemReportStatus;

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

/** 受托厂的完工与出厂放行申报。 */
@Entity
@Table(name = "oem_report")
@Getter
@Setter
@NoArgsConstructor
public class OemReport {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long moId;

    @Enumerated(EnumType.STRING)
    private OemReportStatus status;

    private BigDecimal actualQty;

    private java.math.BigDecimal oemRetainQty;

    private LocalDate mfgDate;

    private String extBatchNo;

    private String releaseReportNo;

    private String releasedBy;
    private boolean qsoReviewed;
    private String qsoReviewer;
    private LocalDate qsoReviewedDate;

    private String balanceNote;

    /** 生产日期早于发料日期时的说明。 */
    private String mfgDateNote;

    private String submittedBy;

    private LocalDateTime submittedAt;

    private String reviewedBy;

    private LocalDateTime reviewedAt;

    private String reviewNote;

    /** 品牌方完工登记和这份申报不一致的地方，以及原因。 */
    private String acceptDiff;

    private String acceptNote;

    /** 采纳后对应的成品批次。 */
    private Long batchId;

    /** 这张单还有后续批次，这次只是其中一批。 */
    private boolean moreBatches;
}
