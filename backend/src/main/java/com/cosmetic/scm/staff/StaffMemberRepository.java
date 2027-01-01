package com.cosmetic.scm.staff;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StaffMemberRepository extends JpaRepository<StaffMember, Long> {

    List<StaffMember> findAllByOrderByStaffNoAsc();

    List<StaffMember> findByLeftOnIsNullOrderByStaffNoAsc();

    /** 那天在职的人（入职日到离职日前一天）。 */
    @Query("select s from StaffMember s where s.hiredOn <= :day and (s.leftOn is null or s.leftOn > :day) order by s.staffNo")
    List<StaffMember> findOnDuty(@Param("day") LocalDate day);

    boolean existsByStaffNo(String staffNo);

    boolean existsByStaffNoAndIdNot(String staffNo, Long id);

    boolean existsByUsername(String username);

    boolean existsByUsernameAndIdNot(String username, Long id);

    Optional<StaffMember> findFirstByUsername(String username);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from StaffMember x where x.id = :id")
    Optional<StaffMember> lockById(@Param("id") Long id);
}
