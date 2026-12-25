package com.cosmetic.scm.keymaterial;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RawSampleTxnRepository extends JpaRepository<RawSampleTxn, Long> {

    List<RawSampleTxn> findBySampleIdInOrderById(Collection<Long> sampleIds);
}
