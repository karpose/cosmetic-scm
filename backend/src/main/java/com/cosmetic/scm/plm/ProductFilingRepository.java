package com.cosmetic.scm.plm;

import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;

import com.cosmetic.scm.domain.FilingStatus;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductFilingRepository extends JpaRepository<ProductFiling, Long> {

    interface SpecOf {
        Long getId();
        Long getMainId();
    }

    /** 这些成品里属于其他规格的，和它们的主规格。注册备案只登记在主规格上。 */
    @Query("select i.id as id, i.mainItemId as mainId from Item i where i.id in :ids and i.mainItemId is not null")
    List<SpecOf> findSpecs(@Param("ids") java.util.Collection<Long> ids);

    List<ProductFiling> findTop300ByOrderByIdDesc();

    List<ProductFiling> findAllByOrderByIdDesc();

    List<ProductFiling> findByFgItemIdOrderByIdDesc(Long fgItemId);

    List<ProductFiling> findByFgItemIdAndStatusOrderByIdDesc(Long fgItemId, FilingStatus status);

    List<ProductFiling> findByFgItemIdInAndStatus(java.util.Collection<Long> fgItemIds, FilingStatus status);

    List<ProductFiling> findByFgItemIdInAndStatusIn(java.util.Collection<Long> fgItemIds, java.util.Collection<FilingStatus> statuses);

    List<ProductFiling> findByStatus(FilingStatus status);

    List<ProductFiling> findByStatusOrderById(FilingStatus status);

    List<ProductFiling> findBySubmittedDateBetweenOrderById(LocalDate from, LocalDate to);

    List<ProductFiling> findByFormulaVersionIdAndStatus(Long formulaVersionId, FilingStatus status);

    /** 先锁成品再锁备案时用：只查这一列，不把备案读进持久化上下文。成品登记后不变。 */
    @Query("select x.fgItemId from ProductFiling x where x.id = :id")
    Optional<Long> findFgItemIdById(@Param("id") Long id);

    /** 状态流转前先锁行：并发时第二个请求排队，读到新状态后按业务规则拒绝。只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from ProductFiling x where x.id = :id")
    Optional<ProductFiling> lockById(@Param("id") Long id);
}
