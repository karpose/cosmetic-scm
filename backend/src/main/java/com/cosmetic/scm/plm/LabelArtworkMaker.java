package com.cosmetic.scm.plm;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 标签上印的一家生产企业。名称、地址、许可证编号是登记当时主数据的快照。 */
@Entity
@Table(name = "label_artwork_maker")
@Getter
@Setter
@NoArgsConstructor
public class LabelArtworkMaker {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long artworkId;

    private Long partnerId;

    private String name;

    private String address;

    private String licenseNo;

    /** 标注多家时，怎么从标签看出具体是哪一家（如“批号以 A3 开头”）。 */
    private String codeHint;
}
