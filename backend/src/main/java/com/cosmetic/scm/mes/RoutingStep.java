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

/** 某个工艺路线版本的一道工序，提交后不改。发料时固化到批记录，之后换版本不影响已发料的工单。 */
@Entity
@Table(name = "routing_version_step")
@Getter
@Setter
@NoArgsConstructor
public class RoutingStep {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long versionId;

    private Integer stepNo;

    private String name;

    private String instruction;

    private boolean critical;

    private String ipcName;

    private BigDecimal ipcMin;

    private BigDecimal ipcMax;

    private String ipcUnit;

    /** 配制料体的工序。自有工厂只做配制或只做灌装时，批记录只带自己这一段。 */
    private boolean bulkStep;

    /** 执行时必须选择设备（校准有效、未停用）。 */
    private boolean requiresEquipment;
}
