package com.cosmetic.scm.qms;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditLogReviewRepository extends JpaRepository<AuditLogReview, Long> {

    List<AuditLogReview> findAllByOrderByReviewDateDescIdDesc();
}
