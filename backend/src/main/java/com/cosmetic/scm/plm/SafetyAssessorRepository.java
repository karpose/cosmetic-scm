package com.cosmetic.scm.plm;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SafetyAssessorRepository extends JpaRepository<SafetyAssessor, Long> {

    List<SafetyAssessor> findAllByOrderByActiveDescNameAsc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from SafetyAssessor a where a.id = :id")
    Optional<SafetyAssessor> lockById(@Param("id") Long id);
}
