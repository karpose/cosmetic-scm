package com.cosmetic.scm.plm;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ComplianceClaimLineRepository extends JpaRepository<ComplianceClaimLine, Long> {

    List<ComplianceClaimLine> findByDocIdInOrderById(Collection<Long> docIds);
}
