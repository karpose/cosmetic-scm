package com.cosmetic.scm.sourcing;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RfqRequestLinkRepository extends JpaRepository<RfqRequestLink, Long> {

    List<RfqRequestLink> findByRfqIdIn(Collection<Long> rfqIds);

    List<RfqRequestLink> findByRfqLineIdIn(Collection<Long> rfqLineIds);

    List<RfqRequestLink> findByRequestLineIdIn(Collection<Long> requestLineIds);
}
