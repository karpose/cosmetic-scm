package com.cosmetic.scm.oemsupervision;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.cosmetic.scm.domain.OemChangeStatus;

import jakarta.persistence.LockModeType;

public interface OemChangeRepository extends JpaRepository<OemChange, Long> {

    /** 只在写事务里用，事务第一句。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from OemChange c where c.id = :id")
    Optional<OemChange> lockById(@Param("id") Long id);

    List<OemChange> findTop300ByOrderByIdDesc();

    List<OemChange> findByFoundOnBetweenOrderByIdDesc(LocalDate from, LocalDate to);

    List<OemChange> findByStatusOrderById(OemChangeStatus status);

    List<OemChange> findByFactoryIdOrderByIdDesc(Long factoryId);

    Optional<OemChange> findFirstByFactoryIdAndStatusOrderById(Long factoryId, OemChangeStatus status);
}
