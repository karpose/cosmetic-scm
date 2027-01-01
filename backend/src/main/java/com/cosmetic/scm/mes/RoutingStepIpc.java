package com.cosmetic.scm.mes;

import java.math.BigDecimal;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 工艺路线某道工序的多参数过程检验定义（支持定量 NUMERIC 和定性 QUALITATIVE）。 */
@Entity
@Table(name = "routing_step_ipc")
@Getter
@Setter
@NoArgsConstructor
public class RoutingStepIpc {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long routingStepId;

    private Integer seqNo;

    private String name;

    /** NUMERIC 或 QUALITATIVE */
    private String valueType;

    private BigDecimal ipcMin;

    private BigDecimal ipcMax;

    private String ipcUnit;

    /** 定性检验的期望标准描述，如“白色均匀乳霜，无异味”。 */
    private String expectedText;
}
