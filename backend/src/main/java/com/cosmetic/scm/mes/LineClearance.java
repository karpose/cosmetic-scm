package com.cosmetic.scm.mes;

import java.time.LocalDateTime;

import com.cosmetic.scm.domain.ClearancePhase;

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

/** 清场确认。开工前没有清场不能开始工序，完工后没有清场不能入库。 */
@Entity
@Table(name = "line_clearance")
@Getter
@Setter
@NoArgsConstructor
public class LineClearance {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long moId;

    @Enumerated(EnumType.STRING)
    private ClearancePhase phase;

    private String area;

    private String prevProduct;

    private String note;

    private String signedBy;

    private LocalDateTime signedAt;

    /** 登记在“生产区域”里的区域；area 是当时的名称。 */
    private Long areaId;

    /** 单子 id/阶段，保证一个阶段只有一条有效记录；作废后置空。 */
    private String dupKey;

    private String voidedBy;

    private LocalDateTime voidedAt;

    private String voidReason;

    private boolean materialsCleared = true;

    private boolean equipmentCleaned = true;

    private boolean documentsCleared = true;
}
