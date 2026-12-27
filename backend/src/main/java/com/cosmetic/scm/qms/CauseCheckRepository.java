package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.CauseCheckStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CauseCheckRepository extends JpaRepository<CauseCheck, Long> {

    List<CauseCheck> findTop300ByOrderByIdDesc();

    List<CauseCheck> findAllByOrderByIdDesc();

    List<CauseCheck> findByHappenedOnBetweenOrderByIdDesc(LocalDate from, LocalDate to);

    List<CauseCheck> findByStatusInOrderById(Collection<CauseCheckStatus> statuses);

    /** 状态流转前先锁行。只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from CauseCheck x where x.id = :id")
    Optional<CauseCheck> lockById(@Param("id") Long id);
}
