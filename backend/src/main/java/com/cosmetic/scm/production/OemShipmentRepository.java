package com.cosmetic.scm.production;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OemShipmentRepository extends JpaRepository<OemShipment, Long> {

    List<OemShipment> findTop200ByOrderByIdDesc();

    List<OemShipment> findByFactoryIdOrderByIdDesc(Long factoryId);

    List<OemShipment> findByMoIdOrderByIdDesc(Long moId);

    long countByStatus(String status);
}
