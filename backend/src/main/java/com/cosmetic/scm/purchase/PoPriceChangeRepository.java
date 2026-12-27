package com.cosmetic.scm.purchase;

import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.PriceChangeStatus;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PoPriceChangeRepository extends JpaRepository<PoPriceChange, Long> {

    List<PoPriceChange> findByStatusOrderById(PriceChangeStatus status);

    List<PoPriceChange> findByPoIdAndStatus(Long poId, PriceChangeStatus status);

    boolean existsByPoIdAndStatus(Long poId, PriceChangeStatus status);

    /** 只查采购单 id：签批先锁采购单，再读申请。 */
    @Query("select x.poId from PoPriceChange x where x.id = :id")
    Optional<Long> findPoIdById(@Param("id") Long id);
}
