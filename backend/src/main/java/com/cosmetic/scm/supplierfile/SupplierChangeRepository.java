package com.cosmetic.scm.supplierfile;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.SupplierChangeStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SupplierChangeRepository extends JpaRepository<SupplierChange, Long> {

    List<SupplierChange> findTop300ByOrderByIdDesc();

    List<SupplierChange> findByFoundOnBetweenOrderByIdDesc(LocalDate from, LocalDate to);

    List<SupplierChange> findByStatusInOrderById(Collection<SupplierChangeStatus> statuses);

    List<SupplierChange> findBySupplierIdAndStatusInOrderById(Long supplierId, Collection<SupplierChangeStatus> statuses);

    /** 只在写事务里用，事务第一句。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from SupplierChange x where x.id = :id")
    Optional<SupplierChange> lockById(@Param("id") Long id);
}
