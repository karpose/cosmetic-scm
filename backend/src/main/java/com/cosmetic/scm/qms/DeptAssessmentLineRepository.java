package com.cosmetic.scm.qms;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DeptAssessmentLineRepository extends JpaRepository<DeptAssessmentLine, Long> {

    List<DeptAssessmentLine> findByAssessmentIdInOrderById(Collection<Long> assessmentIds);
}
