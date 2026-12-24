package com.cosmetic.scm.production;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OemMaterialReceiptRepository extends JpaRepository<OemMaterialReceipt, Long> {

    List<OemMaterialReceipt> findTop300ByOrderByIdDesc();

    List<OemMaterialReceipt> findTop200ByFactoryIdOrderByIdDesc(Long factoryId);

    List<OemMaterialReceipt> findByIssueIdIn(Collection<Long> issueIds);

    List<OemMaterialReceipt> findByReceivedOnBetweenOrderById(LocalDate from, LocalDate to);

    /** 有差异、质量部门还没处理的。 */
    List<OemMaterialReceipt> findByHasProblemTrueAndResolvedAtIsNullOrderById();

    boolean existsByMoIdAndHasProblemTrueAndResolvedAtIsNull(Long moId);

    /** 先锁委托单再锁签收记录。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from OemMaterialReceipt r where r.id = :id and r.moId = :moId")
    Optional<OemMaterialReceipt> lockByIdAndMoId(@Param("id") Long id, @Param("moId") Long moId);
}
