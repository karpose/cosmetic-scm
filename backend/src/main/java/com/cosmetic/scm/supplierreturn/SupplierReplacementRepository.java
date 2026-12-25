package com.cosmetic.scm.supplierreturn;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SupplierReplacementRepository extends JpaRepository<SupplierReplacement, Long> {

    List<SupplierReplacement> findByReturnIdInOrderById(Collection<Long> returnIds);

    Optional<SupplierReplacement> findByBatchId(Long batchId);
}
