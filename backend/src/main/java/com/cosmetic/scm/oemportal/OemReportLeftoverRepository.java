package com.cosmetic.scm.oemportal;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OemReportLeftoverRepository extends JpaRepository<OemReportLeftover, Long> {

    List<OemReportLeftover> findByReportIdIn(Collection<Long> reportIds);
}
