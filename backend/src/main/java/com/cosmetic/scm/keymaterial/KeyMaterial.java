package com.cosmetic.scm.keymaterial;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.KeyMaterialStatus;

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

/** 关键原料目录里的一条：认定理由和留样要求。登记后内容不能改，要改重新登记，签批后替换旧的。 */
@Entity
@Table(name = "key_material")
@Getter
@Setter
@NoArgsConstructor
public class KeyMaterial {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String entryNo;

    private Long itemId;

    private String reason;

    private String spec;

    private String storageReq;

    /** 每批至少留多少，物料单位。 */
    private BigDecimal minQty;

    private String qtyBasis;

    /** 有效期届满后再保存几个月。 */
    private int keepMonths;

    @Enumerated(EnumType.STRING)
    private KeyMaterialStatus status;

    /** 从什么时候起列为关键原料；重新登记替换旧记录的沿用旧的。 */
    private LocalDateTime effectiveFrom;

    private String createdBy;

    private LocalDateTime createdAt;

    private String signedBy;

    private LocalDateTime signedAt;

    private String rejectNote;

    private String retireReason;

    private String retiredBy;

    private LocalDateTime retiredAt;

    /** 到 at 为止在不在目录内。 */
    public boolean listedAt(LocalDateTime at) {
        return signedAt != null && signedAt.isBefore(at) && (retiredAt == null || !retiredAt.isBefore(at));
    }
}
