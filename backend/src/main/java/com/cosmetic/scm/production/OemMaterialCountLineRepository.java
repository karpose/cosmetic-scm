package com.cosmetic.scm.production;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OemMaterialCountLineRepository extends JpaRepository<OemMaterialCountLine, Long> {

    List<OemMaterialCountLine> findByCountIdInOrderByBatchId(Collection<Long> countIds);
}
