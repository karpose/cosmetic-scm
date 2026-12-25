package com.cosmetic.scm.oemportal;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.DelayCause;
import com.cosmetic.scm.domain.OemStage;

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

/** 受托厂回传的进度记录，只增不改。 */
@Entity
@Table(name = "oem_progress")
@Getter
@Setter
@NoArgsConstructor
public class OemProgress {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long moId;

    @Enumerated(EnumType.STRING)
    private OemStage stage;

    /** 这次新承诺或改过的交期，没变的为空。 */
    private LocalDate promiseDate;

    /** 交期晚于计划、或者比上次承诺晚的原因，具体情况写在 note 里。 */
    @Enumerated(EnumType.STRING)
    private DelayCause delayCause;

    private String note;

    /** 受托厂不用门户，由品牌方登记的。 */
    private boolean offline;

    private String factoryPerson;

    private String createdBy;

    private LocalDateTime createdAt;
}
