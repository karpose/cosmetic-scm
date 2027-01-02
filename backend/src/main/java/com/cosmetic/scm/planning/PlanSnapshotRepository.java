package com.cosmetic.scm.planning;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PlanSnapshotRepository extends JpaRepository<PlanSnapshot, Long> {

    List<PlanSnapshot> findTop100ByOrderByIdDesc();
}
