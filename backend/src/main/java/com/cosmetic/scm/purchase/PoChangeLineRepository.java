package com.cosmetic.scm.purchase;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PoChangeLineRepository extends JpaRepository<PoChangeLine, Long> {

    List<PoChangeLine> findByChangeIdInOrderById(Collection<Long> changeIds);
}
