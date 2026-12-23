package com.cosmetic.scm.plm;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ConsistencyReviewLineRepository extends JpaRepository<ConsistencyReviewLine, Long> {

    List<ConsistencyReviewLine> findByReviewIdInOrderById(Collection<Long> reviewIds);
}
