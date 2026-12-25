package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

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

import com.cosmetic.scm.domain.PoChangeStatus;

/** 生产单的一次变更：改计划数量、计划日期。生效后不再改动。 */
@Entity
@Table(name = "mo_change")
@Getter
@Setter
@NoArgsConstructor
public class MoChange {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long moId;

    @Enumerated(EnumType.STRING)
    private PoChangeStatus status;

    private BigDecimal oldQty;

    private BigDecimal newQty;

    private LocalDate oldDate;

    private LocalDate newDate;

    private String reason;

    private String requestedBy;

    private LocalDateTime requestedAt;

    private String decidedBy;

    private LocalDateTime decidedAt;

    private String decisionNote;

    /** 生效后是第几版。 */
    private Integer revisionNo;

    /** 改了什么，不含原因，受托厂也能看。 */
    public String text() {
        String qty = oldQty.compareTo(newQty) == 0 ? "" : "计划数量 " + plain(oldQty) + " 改为 " + plain(newQty);
        String date = java.util.Objects.equals(oldDate, newDate) ? "" : "计划日期 " + oldDate + " 改为 " + newDate;
        return qty.isEmpty() ? date : date.isEmpty() ? qty : qty + "，" + date;
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
