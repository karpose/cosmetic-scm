package com.cosmetic.scm.staff;

import java.time.LocalDate;
import java.time.LocalDateTime;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 一位从业人员。离职后档案保留，不删除（健康档案至少保存 3 年）。 */
@Entity
@Table(name = "staff_member")
@Getter
@Setter
@NoArgsConstructor
public class StaffMember {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String staffNo;

    private String name;

    /** 对应的系统账号，没有账号的为空。 */
    private String username;

    private Long departmentId;

    private String postName;

    /** 直接从事化妆品生产活动：上岗前和每年要健康检查，由质量部认定。 */
    private boolean directProduction;

    private LocalDate hiredOn;

    /** 现岗位的上岗日期。 */
    private LocalDate postSince;

    private LocalDate leftOn;

    private String leaveReason;

    private String createdBy;

    private LocalDateTime createdAt;

    private String updatedBy;

    private LocalDateTime updatedAt;
}
