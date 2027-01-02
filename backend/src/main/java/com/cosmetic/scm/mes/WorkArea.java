package com.cosmetic.scm.mes;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 生产区域。同一区域同一时间只能有一张单在做，清场时从这里选。 */
@Entity
@Table(name = "work_area")
@Getter
@Setter
@NoArgsConstructor
public class WorkArea {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;

    private String note;

    private boolean active;

    private String createdBy;

    private LocalDateTime createdAt;

    /** 关联的温湿度/环境监测区域（storage_area），用于批记录关联生产期间的环境监测快照。 */
    private Long storageAreaId;

    /** 日标准产能（件或 kg/天），用于 APS 有限产能负荷核算。 */
    private BigDecimal dailyCapacity;

    /** 换产清场耗时（小时），用于 APS 排产切换评估。 */
    private BigDecimal changeoverHours = BigDecimal.ZERO;
}
