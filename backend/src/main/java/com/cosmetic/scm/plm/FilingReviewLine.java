package com.cosmetic.scm.plm;

import com.cosmetic.scm.domain.FilingReviewItem;
import com.cosmetic.scm.domain.FilingReviewResult;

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

/** 一轮审核里的一项。 */
@Entity
@Table(name = "filing_review_item")
@Getter
@Setter
@NoArgsConstructor
public class FilingReviewLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long reviewId;

    @Enumerated(EnumType.STRING)
    private FilingReviewItem item;

    @Enumerated(EnumType.STRING)
    private FilingReviewResult result;

    private String note;
}
