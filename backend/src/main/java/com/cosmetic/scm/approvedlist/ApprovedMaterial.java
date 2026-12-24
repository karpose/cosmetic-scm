package com.cosmetic.scm.approvedlist;

import java.time.LocalDateTime;

import com.cosmetic.scm.domain.ApprovedMaterialStatus;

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

/** 合格物料供应商名录的一条：一家供应商、一种物料、一家生产企业。内容不改，变了重新登记，签批后旧的移出。 */
@Entity
@Table(name = "approved_material")
@Getter
@Setter
@NoArgsConstructor
public class ApprovedMaterial {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String entryNo;

    private Long supplierId;

    private Long itemId;

    private String makerName;

    private String makerAddress;

    private String qualityReq;

    private String basis;

    @Enumerated(EnumType.STRING)
    private ApprovedMaterialStatus status;

    private String createdBy;

    private LocalDateTime createdAt;

    private String signedBy;

    private LocalDateTime signedAt;

    /** 签批时这家供应商最近一次审核。 */
    private Long auditId;

    private String rejectNote;

    private String retireReason;

    private String retiredBy;

    private LocalDateTime retiredAt;

    /** 某一时刻在不在名录内。 */
    public boolean listedAt(LocalDateTime at) {
        return signedAt != null && signedAt.isBefore(at) && (retiredAt == null || !retiredAt.isBefore(at));
    }
}
