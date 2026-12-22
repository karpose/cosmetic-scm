package com.cosmetic.scm.plm;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.FilingReviewSubject;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FilingReviewRepository extends JpaRepository<FilingReview, Long> {

    List<FilingReview> findBySubjectAndSubjectIdOrderByRoundNo(FilingReviewSubject subject, Long subjectId);

    Optional<FilingReview> findFirstBySubjectAndSubjectIdOrderByRoundNoDesc(FilingReviewSubject subject, Long subjectId);

    List<FilingReview> findBySubjectAndSubjectIdIn(FilingReviewSubject subject, Collection<Long> subjectIds);
}
