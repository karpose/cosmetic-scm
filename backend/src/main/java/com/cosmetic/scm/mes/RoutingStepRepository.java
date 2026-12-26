package com.cosmetic.scm.mes;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RoutingStepRepository extends JpaRepository<RoutingStep, Long> {

    /** 成品当前生效的工艺路线；还没有签批过的为空。 */
    @Query("""
            select s from RoutingStep s join RoutingVersion v on v.id = s.versionId
            where v.fgItemId = :fgItemId and v.status = com.cosmetic.scm.domain.RoutingStatus.EFFECTIVE order by s.stepNo
            """)
    List<RoutingStep> findEffective(@Param("fgItemId") Long fgItemId);

    List<RoutingStep> findByVersionIdInOrderByStepNo(Collection<Long> versionIds);
}
