package com.cosmetic.scm.mes;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BatchWeighingCheckRepository extends JpaRepository<BatchWeighingCheck, Long> {

    List<BatchWeighingCheck> findByMoIdOrderByIdAsc(Long moId);
}
