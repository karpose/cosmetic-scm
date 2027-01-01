package com.cosmetic.scm.mes;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.ClearancePhase;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LineClearanceRepository extends JpaRepository<LineClearance, Long> {

    /** 含作废的，给批记录显示用。 */
    List<LineClearance> findByMoIdOrderById(Long moId);

    List<LineClearance> findByMoIdInAndVoidedAtIsNull(Collection<Long> moIds);

    boolean existsByMoIdAndPhaseAndVoidedAtIsNull(Long moId, ClearancePhase phase);

    Optional<LineClearance> findFirstByMoIdAndPhaseAndVoidedAtIsNull(Long moId, ClearancePhase phase);

    /** 占着这个区域的单子：清过场开工、还没有完工后清场的。整批报废的也要清场以后才让出来，取消的没有开工。 */
    @Query("""
            select m.moNo from LineClearance c join MfgOrder m on m.id = c.moId
            where c.areaId = :areaId and c.phase = com.cosmetic.scm.domain.ClearancePhase.BEFORE and c.voidedAt is null and c.moId <> :moId
              and m.status in (com.cosmetic.scm.domain.MoStatus.ISSUED, com.cosmetic.scm.domain.MoStatus.SCRAPPED)
              and not exists (select a.id from LineClearance a where a.moId = c.moId and a.phase = com.cosmetic.scm.domain.ClearancePhase.AFTER and a.voidedAt is null)
            order by m.id
            """)
    List<String> occupiedBy(@Param("areaId") Long areaId, @Param("moId") Long moId);

    /** 整批报废但还没做完工后清场、仍占着生产区域的清场记录。 */
    @Query("""
            select c from LineClearance c join MfgOrder m on m.id = c.moId
            where c.phase = com.cosmetic.scm.domain.ClearancePhase.BEFORE and c.voidedAt is null
              and m.status = com.cosmetic.scm.domain.MoStatus.SCRAPPED
              and not exists (select a.id from LineClearance a where a.moId = c.moId and a.phase = com.cosmetic.scm.domain.ClearancePhase.AFTER and a.voidedAt is null)
            order by m.id
            """)
    List<LineClearance> findScrappedUncleared();

    /** 这个区域最近一次开工的是哪张单。 */
    Optional<LineClearance> findFirstByAreaIdAndPhaseAndVoidedAtIsNullOrderByIdDesc(Long areaId, ClearancePhase phase);
}
