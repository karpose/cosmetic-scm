package com.cosmetic.scm.production;

import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.PriceChangeStatus;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MoFeeChangeRepository extends JpaRepository<MoFeeChange, Long> {

    List<MoFeeChange> findByStatusOrderById(PriceChangeStatus status);

    List<MoFeeChange> findByMoIdAndStatus(Long moId, PriceChangeStatus status);

    boolean existsByMoIdAndStatus(Long moId, PriceChangeStatus status);

    /** 只查委托单 id：签批先锁委托单，再读申请。 */
    @Query("select x.moId from MoFeeChange x where x.id = :id")
    Optional<Long> findMoIdById(@Param("id") Long id);
}
