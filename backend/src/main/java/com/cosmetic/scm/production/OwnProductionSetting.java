package com.cosmetic.scm.production;

import java.time.LocalDateTime;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 自有生产开关，只有一行（id 固定为 1）。关闭时不能下自产工单、维护工艺路线。 */
@Entity
@Table(name = "own_production_setting")
@Getter
@Setter
@NoArgsConstructor
public class OwnProductionSetting {

    @Id
    private Long id;

    private boolean enabled;

    private String reason;

    private String changedBy;

    private LocalDateTime changedAt;
}
