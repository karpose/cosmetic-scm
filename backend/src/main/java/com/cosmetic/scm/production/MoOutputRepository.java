package com.cosmetic.scm.production;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface MoOutputRepository extends JpaRepository<MoOutput, Long> {

    List<MoOutput> findByMoIdOrderBySeqNo(Long moId);

    List<MoOutput> findByMoIdInOrderByMoIdAscSeqNoAsc(Collection<Long> moIds);

    default Map<Long, List<MoOutput>> byOrder(Collection<Long> moIds) {
        return moIds.isEmpty() ? Map.of() : findByMoIdInOrderByMoIdAscSeqNoAsc(moIds).stream().collect(Collectors.groupingBy(MoOutput::getMoId));
    }

    /** 一个成品在一段时间内完工入库的各批，新的在前。 */
    @Query("""
            select o from MoOutput o where o.createdAt >= :from and o.createdAt < :to
              and exists (select 1 from MfgOrder m where m.id = o.moId and m.fgItemId = :fgItemId) order by o.id desc""")
    List<MoOutput> findByFg(@Param("fgItemId") Long fgItemId, @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 一家受托厂某个时间以前完工入库的各批，委外加工费按批结算用。 */
    @Query("""
            select o from MoOutput o where o.createdAt < :before
              and exists (select 1 from MfgOrder m where m.id = o.moId and m.factoryId = :factoryId and m.moType = com.cosmetic.scm.domain.MoType.OEM) order by o.id""")
    List<MoOutput> findByFactoryBefore(@Param("factoryId") Long factoryId, @Param("before") LocalDateTime before);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from MoOutput o where o.id = :id")
    Optional<MoOutput> lockById(@Param("id") Long id);
}
