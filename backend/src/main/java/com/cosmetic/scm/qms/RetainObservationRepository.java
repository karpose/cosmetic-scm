package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RetainObservationRepository extends JpaRepository<RetainObservation, Long> {

    /** 作废前先锁住留样（事务第一句），再用这个取记录。只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from RetainObservation o where o.id = :id and o.sampleId = :sampleId")
    Optional<RetainObservation> lockByIdAndSampleId(@Param("id") Long id, @Param("sampleId") Long sampleId);

    boolean existsByDupKey(String dupKey);

    List<RetainObservation> findBySampleIdInOrderByObservedOnDescIdDesc(Collection<Long> sampleIds);

    /** 这份留样最近一次挂了偏差的有效异常观察：偏差还没关的，再观察到异常就并进同一份偏差。 */
    Optional<RetainObservation> findFirstBySampleIdAndVoidedFalseAndDeviationIdIsNotNullOrderByIdDesc(Long sampleId);

    /** 各份留样截至 asOf 最近一次有效观察的日期。 */
    @Query("select o.sampleId, max(o.observedOn) from RetainObservation o where o.voided = false and o.observedOn <= :asOf group by o.sampleId")
    List<Object[]> lastObserved(@Param("asOf") LocalDate asOf);

    /** 期间内的观察（含作废的），导出用。 */
    List<RetainObservation> findByObservedOnBetweenOrderByObservedOnAscIdAsc(LocalDate from, LocalDate to);

    /** 期间内的有效异常观察，自查用。 */
    List<RetainObservation> findByVoidedFalseAndResultAndObservedOnBetweenOrderByObservedOnAsc(com.cosmetic.scm.domain.RetainObservationResult result,
            LocalDate from, LocalDate to);

    long countByVoidedFalseAndObservedOnBetween(LocalDate from, LocalDate to);
}
