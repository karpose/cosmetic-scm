package com.cosmetic.scm.production;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.cosmetic.scm.domain.PoChangeStatus;

public interface MoChangeRepository extends JpaRepository<MoChange, Long> {

    List<MoChange> findByStatusOrderById(PoChangeStatus status);

    List<MoChange> findByMoIdOrderByIdDesc(Long moId);

    List<MoChange> findByMoIdAndStatus(Long moId, PoChangeStatus status);

    List<MoChange> findByMoIdInAndStatusOrderById(Collection<Long> moIds, PoChangeStatus status);

    List<MoChange> findByRequestedAtGreaterThanEqualAndRequestedAtLessThanOrderById(java.time.LocalDateTime from, java.time.LocalDateTime to);

    boolean existsByMoIdAndStatus(Long moId, PoChangeStatus status);

    /** 只查生产单 id：审批先锁生产单，再读变更。 */
    @Query("select x.moId from MoChange x where x.id = :id")
    Optional<Long> findMoIdById(@Param("id") Long id);
}
