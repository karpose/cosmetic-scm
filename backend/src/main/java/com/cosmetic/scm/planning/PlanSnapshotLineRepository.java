package com.cosmetic.scm.planning;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PlanSnapshotLineRepository extends JpaRepository<PlanSnapshotLine, Long> {

    List<PlanSnapshotLine> findBySnapshotIdOrderByItemCodeAsc(Long snapshotId);
}
