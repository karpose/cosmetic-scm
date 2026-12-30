package com.cosmetic.scm.production;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OemPerfSnapshotRepository extends JpaRepository<OemPerfSnapshot, Long> {

    List<OemPerfSnapshot> findTop200ByOrderByIdDesc();

    List<OemPerfSnapshot> findAllByOrderByIdDesc();

    List<OemPerfSnapshot> findByFactoryIdAndPublishedToOemTrueOrderByIdDesc(Long factoryId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from OemPerfSnapshot s where s.id = :id")
    Optional<OemPerfSnapshot> lockById(@Param("id") Long id);
}
