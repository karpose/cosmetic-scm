package com.cosmetic.scm.staff;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface HealthCheckRepository extends JpaRepository<HealthCheck, Long> {

    List<HealthCheck> findByStaffIdOrderByCheckedOnDescIdDesc(Long staffId);

    List<HealthCheck> findByCheckedOnBetweenOrderByCheckedOnDescIdDesc(LocalDate from, LocalDate to);

    List<HealthCheck> findByStaffIdInAndVoidedAtIsNullAndCheckedOnLessThanEqualOrderByCheckedOnAscIdAsc(Collection<Long> staffIds, LocalDate day);

    boolean existsByDupKey(String dupKey);

    /** 只在写事务里用，先锁人员。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from HealthCheck x where x.id = :id and x.staffId = :staffId")
    Optional<HealthCheck> lockByIdAndStaffId(@Param("id") Long id, @Param("staffId") Long staffId);
}
