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

/** 批生产记录某道工序的多参数/定性过程检验实测项。 */
@Entity
@Table(name = "batch_record_step_ipc")
@Getter
@Setter
@NoArgsConstructor
public class BatchRecordStepIpc {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long stepId;

    private Integer seqNo;

    private String name;

    /** NUMERIC 或 QUALITATIVE */
    private String valueType;

    private BigDecimal ipcMin;

    private BigDecimal ipcMax;

    private String ipcUnit;

    private String expectedText;

    private BigDecimal ipcValue;

    private String textValue;

    private Boolean ipcPass;

    private Long deviationId;
}
