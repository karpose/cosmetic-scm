package com.cosmetic.scm.supplierfile;

import java.util.Collection;
import java.util.List;
import java.util.Optional;


import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SupplierLicenseRepository extends JpaRepository<SupplierLicense, Long> {

    List<SupplierLicense> findAllByOrderByIdDesc();

    /** 在用的：没换证也没作废。 */
    @Query("select x from SupplierLicense x where x.replacedById is null and x.voidedAt is null order by x.id")
    List<SupplierLicense> findCurrent();

    @Query("select x from SupplierLicense x where x.supplierId in :ids and x.replacedById is null and x.voidedAt is null order by x.id")
    List<SupplierLicense> findCurrentOf(@Param("ids") Collection<Long> supplierIds);

    /** 只在写事务里用，事务第一句。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from SupplierLicense x where x.id = :id")
    Optional<SupplierLicense> lockById(@Param("id") Long id);
}
