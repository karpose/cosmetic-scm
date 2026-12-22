package com.cosmetic.scm.plm;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FilingReviewLineRepository extends JpaRepository<FilingReviewLine, Long> {

    List<FilingReviewLine> findByReviewIdInOrderById(Collection<Long> reviewIds);
}
