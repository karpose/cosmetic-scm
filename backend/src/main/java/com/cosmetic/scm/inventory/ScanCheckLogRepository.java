package com.cosmetic.scm.inventory;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ScanCheckLogRepository extends JpaRepository<ScanCheckLog, Long> {

    List<ScanCheckLog> findTop50ByOrderByIdDesc();

    List<ScanCheckLog> findByRefTypeAndRefNoInOrderByIdDesc(String refType, Collection<String> refNos);

    boolean existsByRefTypeAndRefNoAndPassedTrue(String refType, String refNo);
}
