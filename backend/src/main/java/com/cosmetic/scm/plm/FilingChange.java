package com.cosmetic.scm.plm;

import com.cosmetic.scm.domain.FilingChangeItem;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 一次变更涉及的一个事项。 */
@Entity
@Table(name = "filing_change")
@Getter
@Setter
@NoArgsConstructor
public class FilingChange {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long filingId;

    @Enumerated(EnumType.STRING)
    private FilingChangeItem changeItem;

    /** 从什么改成什么。 */
    private String detail;
}
