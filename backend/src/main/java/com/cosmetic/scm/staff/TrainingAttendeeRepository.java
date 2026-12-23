package com.cosmetic.scm.staff;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TrainingAttendeeRepository extends JpaRepository<TrainingAttendee, Long> {

    /** 某人对某岗位最早一次入职或调岗培训考核合格的日期。 */
    interface PostPass {
        Long getStaffId();

        String getPostName();

        LocalDate getPassedOn();
    }

    List<TrainingAttendee> findBySessionIdInOrderById(Collection<Long> sessionIds);

    @Query("select a from TrainingAttendee a, TrainingSession s where a.sessionId = s.id and a.staffId = :staffId order by s.trainedOn desc, s.id desc")
    List<TrainingAttendee> findByStaff(@Param("staffId") Long staffId);

    @Query("""
            select a.staffId as staffId, s.targetPost as postName, min(s.trainedOn) as passedOn from TrainingAttendee a, TrainingSession s
            where a.sessionId = s.id and a.staffId in :staffIds and a.passed = true and s.targetPost is not null
              and s.voidedAt is null and s.trainedOn <= :day group by a.staffId, s.targetPost""")
    List<PostPass> findPostPasses(@Param("staffIds") Collection<Long> staffIds, @Param("day") LocalDate day);

    /** 某个系统账号对应的人在期间内参加有效培训的学时合计，没有返回 null。 */
    @Query("""
            select sum(s.hours) from TrainingAttendee a, TrainingSession s, StaffMember m
            where a.sessionId = s.id and a.staffId = m.id and m.username = :username and s.voidedAt is null
              and s.trainedOn >= :from and s.trainedOn <= :to""")
    java.math.BigDecimal sumHours(@Param("username") String username, @Param("from") LocalDate from, @Param("to") LocalDate to);
}
