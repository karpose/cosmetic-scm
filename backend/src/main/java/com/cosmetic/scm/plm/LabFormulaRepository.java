package com.cosmetic.scm.plm;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LabFormulaRepository extends JpaRepository<LabFormula, Long> {

    List<LabFormula> findByProjectIdOrderByRoundNoDescIdDesc(Long projectId);

    @Query("select coalesce(max(f.roundNo), 0) from LabFormula f where f.projectId = :projectId")
    int maxRoundNo(@Param("projectId") Long projectId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from LabFormula f where f.id = :id")
    Optional<LabFormula> lockById(@Param("id") Long id);
}
