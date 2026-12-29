package com.cosmetic.scm.production;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OemPerfSnapshotRepository extends JpaRepository<OemPerfSnapshot, Long> {

    List<OemPerfSnapshot> findTop200ByOrderByIdDesc();

    List<OemPerfSnapshot> findByFactoryIdAndPublishedToOemTrueOrderByIdDesc(Long factoryId);
}
