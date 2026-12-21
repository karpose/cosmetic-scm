package com.cosmetic.scm.qms;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "access_review")
@Getter
@Setter
public class AccessReview extends ManagementRecord {
    private String reviewScope;
    private int accountCount;
    /** 登记时的在用内部账号和角色，一行一个。列是 LONGTEXT：H2 的 MySQL 模式报成 VARCHAR，不能用 @Lob（会按 CLOB 校验）。 */
    @Column(columnDefinition = "longtext")
    private String accountSnapshot;
    private boolean issuesFound;
    private String findings;
    private String resolution;
}
