package com.cosmetic.scm.production;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OemDisposalRequestRepository extends JpaRepository<OemDisposalRequest, Long> {

    List<OemDisposalRequest> findTop200ByOrderByIdDesc();

    List<OemDisposalRequest> findAllByOrderByIdDesc();

    List<OemDisposalRequest> findByFactoryIdOrderByIdDesc(Long factoryId);

    List<OemDisposalRequest> findByFactoryIdAndStatus(Long factoryId, String status);

    List<OemDisposalRequest> findByStatusOrderByIdAsc(String status);

    long countByStatus(String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from OemDisposalRequest r where r.id = :id")
    Optional<OemDisposalRequest> lockById(@Param("id") Long id);
}
