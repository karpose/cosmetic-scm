package com.cosmetic.scm.recall;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RecallStopAckRepository extends JpaRepository<RecallStopAck, Long> {

    List<RecallStopAck> findByRecallIdIn(Collection<Long> recallIds);

    Optional<RecallStopAck> findByRecallIdAndMoId(Long recallId, Long moId);
}
