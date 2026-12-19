package com.cosmetic.scm.oemqso;

import java.time.LocalDate;
import java.time.LocalDateTime;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "oem_qso")
@Getter
@Setter
public class OemQso {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long partnerId;
    private String name;
    private LocalDate effectiveFrom;
    private LocalDate effectiveTo;
    private String note;
    private String createdBy;
    private LocalDateTime createdAt;
    private boolean voided;
    private String voidReason;
    private String voidedBy;
    private LocalDateTime voidedAt;
}
