package com.cosmetic.scm.mes;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BatchRecordStepCorrectionRepository extends JpaRepository<BatchRecordStepCorrection, Long> {

    List<BatchRecordStepCorrection> findByMoIdOrderByIdDesc(Long moId);

    List<BatchRecordStepCorrection> findByStatusOrderByIdAsc(String status);

    boolean existsByMoIdAndStatus(Long moId, String status);
}
