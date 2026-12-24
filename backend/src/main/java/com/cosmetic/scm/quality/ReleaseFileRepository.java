package com.cosmetic.scm.quality;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ReleaseFileRepository extends JpaRepository<ReleaseFile, Long> {

    List<ReleaseFile> findByDecisionIdInOrderById(Collection<Long> decisionIds);
}
