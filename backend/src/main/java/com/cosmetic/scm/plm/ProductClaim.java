package com.cosmetic.scm.plm;

import java.time.LocalDateTime;

import com.cosmetic.scm.domain.EfficacyClaim;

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

/** 成品宣称的一项功效，和注册备案、标签一致。 */
@Entity
@Table(name = "product_claim")
@Getter
@Setter
@NoArgsConstructor
public class ProductClaim {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long fgItemId;

    @Enumerated(EnumType.STRING)
    private EfficacyClaim claim;

    private String detail;

    private boolean physicalOnly;

    private boolean hairOnly;

    private String createdBy;

    private LocalDateTime createdAt;
}
