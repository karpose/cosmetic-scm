package com.cosmetic.scm.oemqso;

import java.time.LocalDate;
import java.time.LocalDateTime;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

/** 受托厂申报没有声明负责人审核时，质量部门按受托厂纸质审核记录做的登记。只能作废，不能修改。 */
@Entity
@Table(name = "oem_qso_offline")
@Getter
@Setter
public class OemQsoOffline {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long batchId;
    private Long moId;
    private String reviewer;
    private LocalDate reviewedDate;
    private String evidence;
    private String createdBy;
    private LocalDateTime createdAt;
    private boolean voided;
    private String voidReason;
    private String voidedBy;
    private LocalDateTime voidedAt;
    /** 有效时等于 batchId，作废后为空。 */
    private Long dupKey;
}
