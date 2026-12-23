package com.cosmetic.scm.plm;

import com.cosmetic.scm.domain.ConsistencyItem;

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

/** 一致性审核里一项内容的结果，只增不改。 */
@Entity
@Table(name = "consistency_review_item")
@Getter
@Setter
@NoArgsConstructor
public class ConsistencyReviewLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long reviewId;

    @Enumerated(EnumType.STRING)
    private ConsistencyItem item;

    private boolean conform;

    private String note;
}
