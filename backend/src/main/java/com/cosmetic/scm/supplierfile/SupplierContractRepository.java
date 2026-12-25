package com.cosmetic.scm.supplierfile;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.ContractStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SupplierContractRepository extends JpaRepository<SupplierContract, Long> {

    List<SupplierContract> findTop300ByOrderByIdDesc();

    List<SupplierContract> findAllByOrderByIdDesc();

    List<SupplierContract> findByStatusInOrderById(Collection<ContractStatus> statuses);

    List<SupplierContract> findBySupplierIdInAndStatusIn(Collection<Long> supplierIds, Collection<ContractStatus> statuses);

    /** 只在写事务里用，事务第一句。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from SupplierContract x where x.id = :id")
    Optional<SupplierContract> lockById(@Param("id") Long id);
}
