package com.cosmetic.scm.master;

import java.time.LocalDateTime;

import com.cosmetic.scm.domain.RawMaterialKind;
import com.cosmetic.scm.domain.RawMaterialStatus;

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

/** 一种原料、一家生产商、一个质量规格的资料。签批后内容不改，变了重新登记，新的签批后旧的停用。 */
@Entity
@Table(name = "raw_material_profile")
@Getter
@Setter
@NoArgsConstructor
public class RawMaterialProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String profileNo;

    private Long itemId;

    @Enumerated(EnumType.STRING)
    private RawMaterialKind kind;

    private String makerName;

    private String tradeName;

    private String grade;

    private String fileRef;

    private String useLimits;

    private String note;

    @Enumerated(EnumType.STRING)
    private RawMaterialStatus status;

    private String createdBy;

    private LocalDateTime createdAt;

    private String signedBy;

    private LocalDateTime signedAt;

    private String rejectNote;

    private String retireReason;

    private String retiredBy;

    private LocalDateTime retiredAt;

    /** 要维护或变更注册备案信息的成品编码；为空表示不涉及。 */
    private String filingProducts;

    private String filingNote;

    private String filingBy;

    private LocalDateTime filingAt;

    public boolean filingPending() {
        return filingProducts != null && filingAt == null;
    }
}
