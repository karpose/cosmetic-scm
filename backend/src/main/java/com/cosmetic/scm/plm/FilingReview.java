package com.cosmetic.scm.plm;

import java.time.LocalDateTime;
import com.cosmetic.scm.domain.FilingReviewSubject;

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

/** 一轮审核。结论不能改；没通过的在重新送审时补上整改情况。 */
@Entity
@Table(name = "filing_review")
@Getter
@Setter
@NoArgsConstructor
public class FilingReview {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    private FilingReviewSubject subject;

    private Long subjectId;

    private Integer roundNo;

    private boolean passed;

    private String conclusion;

    private String reviewedBy;

    private LocalDateTime reviewedAt;

    private String fixNote;

    private String fixedBy;

    private LocalDateTime fixedAt;
}
