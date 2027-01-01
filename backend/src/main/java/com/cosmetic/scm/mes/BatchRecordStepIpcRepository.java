package com.cosmetic.scm.mes;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BatchRecordStepIpcRepository extends JpaRepository<BatchRecordStepIpc, Long> {

    List<BatchRecordStepIpc> findByStepIdInOrderBySeqNoAsc(Collection<Long> stepIds);

    List<BatchRecordStepIpc> findByStepIdOrderBySeqNoAsc(Long stepId);

    List<BatchRecordStepIpc> findByIpcPassFalseOrderByIdDesc();
}
