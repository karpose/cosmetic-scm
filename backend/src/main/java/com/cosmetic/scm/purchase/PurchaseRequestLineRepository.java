package com.cosmetic.scm.purchase;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PurchaseRequestLineRepository extends JpaRepository<PurchaseRequestLine, Long> {

    List<PurchaseRequestLine> findByRequestIdInOrderByRequestIdAscLineNoAsc(Collection<Long> requestIds);
}
