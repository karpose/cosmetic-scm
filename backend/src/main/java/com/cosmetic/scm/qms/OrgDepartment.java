package com.cosmetic.scm.qms;

import java.time.LocalDateTime;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 部门和书面职责：负责哪些关键环节（OrgFunction 代码，逗号分隔）、负责人和管理人员（内部账号）。 */
@Entity
@Table(name = "org_department")
@Getter
@Setter
@NoArgsConstructor
public class OrgDepartment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;

    private String functions;

    private String headUsername;

    /** 管理人员账号，逗号分隔。 */
    private String staffUsernames;

    private String duties;

    private boolean active;

    private String createdBy;

    private LocalDateTime createdAt;

    private String updatedBy;

    private LocalDateTime updatedAt;
}
