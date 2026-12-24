package com.cosmetic.scm.purchase;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PoPriceChangeLineRepository extends JpaRepository<PoPriceChangeLine, Long> {

    List<PoPriceChangeLine> findByChangeIdInOrderById(Collection<Long> changeIds);
}
