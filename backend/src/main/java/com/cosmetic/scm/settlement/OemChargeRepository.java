package com.cosmetic.scm.settlement;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import com.cosmetic.scm.domain.ChargeKind;
import com.cosmetic.scm.domain.ChargeStatus;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OemChargeRepository extends JpaRepository<OemCharge, Long> {

    List<OemCharge> findTop300ByOrderByIdDesc();

    List<OemCharge> findAllByOrderByIdDesc();

    List<OemCharge> findByFactoryIdAndStatusNotOrderByIdDesc(Long factoryId, ChargeStatus status);

    List<OemCharge> findByFactoryIdAndStatusOrderById(Long factoryId, ChargeStatus status);

    List<OemCharge> findByStatusInOrderById(Collection<ChargeStatus> statuses);

    List<OemCharge> findByStatementId(Long statementId);

    List<OemCharge> findByMoIdInAndStatusNot(Collection<Long> moIds, ChargeStatus status);

    List<OemCharge> findByBatchIdInAndKindAndStatusNot(Collection<Long> batchIds, ChargeKind kind, ChargeStatus status);

    /** 某受托厂已确认、还没扣过的。 */
    @Query("""
            select c from OemCharge c where c.factoryId = :factoryId and c.status = com.cosmetic.scm.domain.ChargeStatus.CONFIRMED
              and c.statementId is null and c.confirmedAt < :before order by c.id""")
    List<OemCharge> findUnsettled(@Param("factoryId") Long factoryId, @Param("before") LocalDateTime before);

    /** 同上，生成对账单时加锁读：和作废扣款互斥，只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select c from OemCharge c where c.factoryId = :factoryId and c.status = com.cosmetic.scm.domain.ChargeStatus.CONFIRMED
              and c.statementId is null and c.confirmedAt < :before order by c.id""")
    List<OemCharge> lockUnsettled(@Param("factoryId") Long factoryId, @Param("before") LocalDateTime before);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from OemCharge c where c.id = :id")
    Optional<OemCharge> lockById(@Param("id") Long id);
}
