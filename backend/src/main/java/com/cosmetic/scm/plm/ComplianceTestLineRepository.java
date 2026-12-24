package com.cosmetic.scm.plm;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ComplianceTestLineRepository extends JpaRepository<ComplianceTestLine, Long> {

    List<ComplianceTestLine> findByDocIdInOrderById(Collection<Long> docIds);
}
