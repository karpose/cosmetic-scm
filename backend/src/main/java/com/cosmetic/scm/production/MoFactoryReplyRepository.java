package com.cosmetic.scm.production;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MoFactoryReplyRepository extends JpaRepository<MoFactoryReply, Long> {

    List<MoFactoryReply> findByMoIdInOrderById(Collection<Long> moIds);

    Optional<MoFactoryReply> findFirstByMoIdOrderByIdDesc(Long moId);

    /** 每张单最近一次回复。 */
    default Map<Long, MoFactoryReply> latest(Collection<Long> moIds) {
        Map<Long, MoFactoryReply> out = new LinkedHashMap<>();
        if (!moIds.isEmpty()) {
            findByMoIdInOrderById(moIds).forEach(r -> out.put(r.getMoId(), r));
        }
        return out;
    }
}
