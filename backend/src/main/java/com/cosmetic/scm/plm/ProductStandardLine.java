package com.cosmetic.scm.plm;

import java.math.BigDecimal;

import com.cosmetic.scm.domain.StandardSection;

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

/** 执行的标准表2、表3 的一项指标。 */
@Entity
@Table(name = "product_standard_line")
@Getter
@Setter
@NoArgsConstructor
public class ProductStandardLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long standardId;

    private Integer lineNo;

    @Enumerated(EnumType.STRING)
    private StandardSection section;

    private String name;

    private BigDecimal minValue;

    private BigDecimal maxValue;

    private String unit;

    private String criteria;

    /** 逗号分隔的质量管理措施 */
    private String measures;

    private String remark;
}
