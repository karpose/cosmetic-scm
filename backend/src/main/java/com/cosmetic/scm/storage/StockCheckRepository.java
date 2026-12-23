package com.cosmetic.scm.storage;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface StockCheckRepository extends JpaRepository<StockCheck, Long> {

    /** 作废前先锁行（事务第一句）。只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from StockCheck c where c.id = :id")
    Optional<StockCheck> lockById(@Param("id") Long id);

    boolean existsByDupKey(String dupKey);

    List<StockCheck> findTop200ByOrderByCheckedOnDescIdDesc();

    List<StockCheck> findByCheckedOnBetweenOrderByCheckedOnAscIdAsc(LocalDate from, LocalDate to);

    long countByVoidedFalseAndCheckedOnBetween(LocalDate from, LocalDate to);

    /** 各仓库截至 asOf 最近一次有效检查的日期：[warehouseId, 日期]。 */
    @Query("select c.warehouseId, max(c.checkedOn) from StockCheck c where c.voided = false and c.checkedOn <= :asOf group by c.warehouseId")
    List<Object[]> lastChecked(@Param("asOf") LocalDate asOf);
}
