package com.cosmetic.scm.oemqso;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OemQsoOfflineRepository extends JpaRepository<OemQsoOffline, Long> {
    List<OemQsoOffline> findByBatchIdOrderByIdDesc(Long batchId);

    List<OemQsoOffline> findByBatchIdInAndVoidedFalse(Collection<Long> batchIds);

    /** 先锁批次再用它取登记，只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from OemQsoOffline x where x.id = :id and x.batchId = :batchId")
    Optional<OemQsoOffline> lockByIdAndBatchId(@Param("id") Long id, @Param("batchId") Long batchId);
}
