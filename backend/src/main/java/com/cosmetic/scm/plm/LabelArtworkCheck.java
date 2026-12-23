package com.cosmetic.scm.plm;

import com.cosmetic.scm.domain.LabelCheckItem;
import com.cosmetic.scm.domain.LabelCheckResult;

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

/** 标签审核一项的结果，批准或退回时写，之后不改。 */
@Entity
@Table(name = "label_artwork_check")
@Getter
@Setter
@NoArgsConstructor
public class LabelArtworkCheck {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long artworkId;

    @Enumerated(EnumType.STRING)
    private LabelCheckItem item;

    @Enumerated(EnumType.STRING)
    private LabelCheckResult result;

    private String note;
}
