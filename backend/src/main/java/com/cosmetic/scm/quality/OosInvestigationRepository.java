package com.cosmetic.scm.quality;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OosInvestigationRepository extends JpaRepository<OosInvestigation, Long> {

    List<OosInvestigation> findAllByOrderByIdDesc();

    List<OosInvestigation> findByBatchIdOrderByIdDesc(Long batchId);

    boolean existsByInspectionId(Long inspectionId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from OosInvestigation x where x.id = :id")
    Optional<OosInvestigation> lockById(@Param("id") Long id);
}
