package com.cosmetic.scm.plm;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LabFormulaLineRepository extends JpaRepository<LabFormulaLine, Long> {

    List<LabFormulaLine> findByLabFormulaIdOrderByLineNoAsc(Long labFormulaId);

    List<LabFormulaLine> findByLabFormulaIdInOrderByLabFormulaIdAscLineNoAsc(Collection<Long> ids);

    void deleteByLabFormulaId(Long labFormulaId);
}
