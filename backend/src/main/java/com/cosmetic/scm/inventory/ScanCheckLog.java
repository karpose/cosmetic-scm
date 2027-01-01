package com.cosmetic.scm.inventory;

import java.time.LocalDateTime;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 发料/出库扫码核对持久化记录，支持单据页面展示核对状态。 */
@Entity
@Table(name = "scan_check_log")
@Getter
@Setter
@NoArgsConstructor
public class ScanCheckLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String refType;

    private String refNo;

    private String expectedText;

    private String scannedText;

    private String missingText;

    private String unexpectedText;

    private boolean passed;

    private String operator;

    private LocalDateTime checkedAt;
}
