package com.cosmetic.scm.master;

import java.math.BigDecimal;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 原料里的一个组分，跟着原料资料一起登记，不单独改。 */
@Entity
@Table(name = "raw_material_component")
@Getter
@Setter
@NoArgsConstructor
public class RawMaterialComponent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long profileId;

    private int lineNo;

    private String cnName;

    private String inciName;

    private String inciKey;

    private String casNo;

    private BigDecimal pct;

    private BigDecimal maxPct;

    /** 限量校验用的含量：有上限按上限。 */
    public BigDecimal limitShare() {
        return maxPct == null ? pct : maxPct;
    }
}
