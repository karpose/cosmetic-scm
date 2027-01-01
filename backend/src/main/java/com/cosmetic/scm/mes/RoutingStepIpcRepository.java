package com.cosmetic.scm.mes;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RoutingStepIpcRepository extends JpaRepository<RoutingStepIpc, Long> {

    List<RoutingStepIpc> findByRoutingStepIdInOrderBySeqNoAsc(Collection<Long> routingStepIds);
}
