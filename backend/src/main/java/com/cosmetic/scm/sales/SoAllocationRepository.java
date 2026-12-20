package com.cosmetic.scm.sales;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SoAllocationRepository extends JpaRepository<SoAllocation, Long> {

    @org.springframework.data.jpa.repository.Query("""
            select case when count(a) > 0 then true else false end from SoAllocation a, SalesOrder o
            where a.soId = o.id and o.orderDate <= :through
            """)
    boolean hasShipmentThrough(@org.springframework.data.repository.query.Param("through") java.time.LocalDate through);

    List<SoAllocation> findBySoIdIn(Collection<Long> soIds);

    List<SoAllocation> findByBatchIdIn(Collection<Long> batchIds);
}
