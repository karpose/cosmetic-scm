package com.cosmetic.scm.purchase;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.PoChangeStatus;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PoChangeRepository extends JpaRepository<PoChange, Long> {

    List<PoChange> findByStatusOrderById(PoChangeStatus status);

    List<PoChange> findByPoIdOrderByIdDesc(Long poId);

    List<PoChange> findByPoIdAndStatus(Long poId, PoChangeStatus status);

    List<PoChange> findByPoIdInAndStatusOrderById(Collection<Long> poIds, PoChangeStatus status);

    boolean existsByPoIdAndStatus(Long poId, PoChangeStatus status);

    /** 只查采购单 id：审批先锁采购单，再读变更。 */
    @Query("select x.poId from PoChange x where x.id = :id")
    Optional<Long> findPoIdById(@Param("id") Long id);
}
