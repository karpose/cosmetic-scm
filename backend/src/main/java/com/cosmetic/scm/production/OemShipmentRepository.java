package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OemShipmentRepository extends JpaRepository<OemShipment, Long> {

    List<OemShipment> findTop200ByOrderByIdDesc();

    List<OemShipment> findAllByOrderByIdDesc();

    List<OemShipment> findByFactoryIdOrderByIdDesc(Long factoryId);

    List<OemShipment> findByMoIdOrderByIdDesc(Long moId);

    List<OemShipment> findByStatusOrderByIdAsc(String status);

    long countByStatus(String status);

    @Query("select coalesce(sum(s.shipQty), 0) from OemShipment s where s.moId = :moId and s.status <> 'CANCELLED'")
    BigDecimal sumActiveShipQtyByMoId(@Param("moId") Long moId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from OemShipment s where s.id = :id")
    Optional<OemShipment> lockById(@Param("id") Long id);
}
