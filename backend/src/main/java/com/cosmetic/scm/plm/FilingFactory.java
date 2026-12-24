package com.cosmetic.scm.plm;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 注册备案填报的一家生产企业。名称、地址、许可证编号是登记当时主数据的快照。 */
@Entity
@Table(name = "filing_factory")
@Getter
@Setter
@NoArgsConstructor
public class FilingFactory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long filingId;

    private Long factoryId;

    private String name;

    private String address;

    private String licenseNo;
}
