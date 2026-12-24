package com.cosmetic.scm.master;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RegulatedSubstanceRepository extends JpaRepository<RegulatedSubstance, Long> {

    List<RegulatedSubstance> findByInciKeyIn(java.util.Collection<String> inciKeys);

    List<RegulatedSubstance> findAllByOrderByCatalogAscInciNameAscVersionNoAsc();

    List<RegulatedSubstance> findByActiveTrue();

    /** 还没施行的条目。 */
    List<RegulatedSubstance> findByActiveTrueAndEffectiveFromAfter(LocalDate today);
}
