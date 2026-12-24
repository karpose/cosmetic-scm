package com.cosmetic.scm.plm;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 执行的标准表1：一种原料和使用目的。名称存快照。 */
@Entity
@Table(name = "product_standard_ingredient")
@Getter
@Setter
@NoArgsConstructor
public class ProductStandardIngredient {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long standardId;

    private Integer lineNo;

    private Long itemId;

    private String name;

    private String purpose;
}
