package com.cosmetic.scm.production;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.MaterialCountStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OemMaterialCountRepository extends JpaRepository<OemMaterialCount, Long> {

    interface LastCount {
        Long getWarehouseId();
        LocalDate getCountedOn();
    }

    /** 每个寄存仓最近一次对账的日期。 */
    @Query("select c.warehouseId as warehouseId, max(c.countedOn) as countedOn from OemMaterialCount c group by c.warehouseId")
    List<LastCount> lastCounts();

    List<OemMaterialCount> findTop200ByOrderByIdDesc();

    List<OemMaterialCount> findTop50ByFactoryIdOrderByIdDesc(Long factoryId);

    List<OemMaterialCount> findByStatusOrderById(MaterialCountStatus status);

    List<OemMaterialCount> findByCountedOnBetweenOrderById(LocalDate from, LocalDate to);

    Optional<OemMaterialCount> findFirstByWarehouseIdAndStatus(Long warehouseId, MaterialCountStatus status);

    Optional<OemMaterialCount> findFirstByWarehouseIdAndCountedOnAndStatusOrderByIdDesc(Long warehouseId, LocalDate countedOn, MaterialCountStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from OemMaterialCount c where c.id = :id")
    Optional<OemMaterialCount> lockById(@Param("id") Long id);
}
