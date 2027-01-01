package com.cosmetic.scm.inventory;

import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.InvDocStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InvDocRepository extends JpaRepository<InvDoc, Long> {

    List<InvDoc> findTop300ByOrderByIdDesc();

    List<InvDoc> findAllByOrderByIdDesc();

    List<InvDoc> findByStatusOrderByIdDesc(InvDocStatus status);

    long countByStatus(InvDocStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from InvDoc d where d.id = :id")
    Optional<InvDoc> lockById(@Param("id") Long id);

    List<InvDoc> findByDocTypeInAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(java.util.Collection<com.cosmetic.scm.domain.InvDocType> types,
                                                                                java.time.LocalDateTime from, java.time.LocalDateTime to);
}
