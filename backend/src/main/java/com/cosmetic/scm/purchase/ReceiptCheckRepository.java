package com.cosmetic.scm.purchase;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ReceiptCheckRepository extends JpaRepository<ReceiptCheck, Long> {

    /** 一批的有效记录（dup_key 就是批次 id）。 */
    Optional<ReceiptCheck> findByDupKey(Long batchId);

    List<ReceiptCheck> findByDupKeyIn(Collection<Long> batchIds);

    List<ReceiptCheck> findByBatchIdOrderByIdDesc(Long batchId);
}
