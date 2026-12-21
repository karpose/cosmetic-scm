package com.cosmetic.scm.qms;

import jakarta.persistence.Entity;
import jakarta.persistence.Lob;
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
    /** 登记时的在用内部账号和角色，一行一个。列是 LONGTEXT，H2 里是 CLOB，用 @Lob 才过得了测试的 ddl validate。 */
    @Lob
    private String accountSnapshot;
    private boolean issuesFound;
    private String findings;
    private String resolution;
}
