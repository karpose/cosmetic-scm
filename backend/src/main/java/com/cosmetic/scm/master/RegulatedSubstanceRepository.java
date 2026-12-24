package com.cosmetic.scm.master;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RegulatedSubstanceRepository extends JpaRepository<RegulatedSubstance, Long> {

    List<RegulatedSubstance> findByInciKeyIn(java.util.Collection<String> inciKeys);

    List<RegulatedSubstance> findAllByOrderByCatalogAscInciNameAsc();

    long countByActiveTrue();

    List<RegulatedSubstance> findByActiveTrue();
}
