package com.cosmetic.scm.recall;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RecallReportRepository extends JpaRepository<RecallReport, Long> {

    List<RecallReport> findByRecallIdInOrderByReportDateAscIdAsc(Collection<Long> recallIds);

    boolean existsByRecallId(Long recallId);
}
