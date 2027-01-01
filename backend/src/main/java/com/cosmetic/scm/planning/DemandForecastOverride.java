package com.cosmetic.scm.planning;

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

/** S&OP 人工月度需求预测修正（大促峰值、新渠道、NPD 新品首批备货）。 */
@Entity
@Table(name = "demand_forecast_override")
@Getter
@Setter
@NoArgsConstructor
public class DemandForecastOverride {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long itemId;

    /** YYYY-MM */
    private String planMonth;

    private BigDecimal forecastQty;

    private String reason;

    private String updatedBy;

    private LocalDateTime updatedAt;
}
