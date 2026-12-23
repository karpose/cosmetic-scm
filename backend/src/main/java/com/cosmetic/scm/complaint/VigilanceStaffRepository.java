package com.cosmetic.scm.complaint;

import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.VigilanceDuty;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 指定人员只有几十条以内，页面整表列出。 */
public interface VigilanceStaffRepository extends JpaRepository<VigilanceStaff, Long> {

    List<VigilanceStaff> findAllByOrderByEndedOnAscIdDesc();

    List<VigilanceStaff> findByEndedOnIsNullOrderById();

    boolean existsByDutyAndUsernameAndEndedOnIsNull(VigilanceDuty duty, String username);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from VigilanceStaff x where x.id = :id")
    Optional<VigilanceStaff> lockById(@Param("id") Long id);
}
