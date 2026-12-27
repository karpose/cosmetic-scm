package com.cosmetic.scm.qms;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SupplierAuditPlanRepository extends JpaRepository<SupplierAuditPlan, Long> {

    List<SupplierAuditPlan> findByPlanYearOrderByPlannedMonthAscIdAsc(Integer planYear);

    List<SupplierAuditPlan> findAllByOrderByPlanYearDescPlannedMonthAscIdAsc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from SupplierAuditPlan x where x.id = :id")
    Optional<SupplierAuditPlan> lockById(@Param("id") Long id);
}
