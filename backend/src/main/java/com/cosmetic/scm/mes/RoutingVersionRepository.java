package com.cosmetic.scm.mes;

import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.RoutingStatus;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface RoutingVersionRepository extends JpaRepository<RoutingVersion, Long> {

    List<RoutingVersion> findByFgItemIdOrderByVersionNoDesc(Long fgItemId);

    List<RoutingVersion> findByStatusOrderById(RoutingStatus status);

    Optional<RoutingVersion> findFirstByFgItemIdAndStatus(Long fgItemId, RoutingStatus status);

    @Query("select v.fgItemId from RoutingVersion v where v.status = com.cosmetic.scm.domain.RoutingStatus.EFFECTIVE")
    List<Long> effectiveItemIds();
}
