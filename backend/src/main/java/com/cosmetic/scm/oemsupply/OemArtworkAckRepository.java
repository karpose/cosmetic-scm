package com.cosmetic.scm.oemsupply;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OemArtworkAckRepository extends JpaRepository<OemArtworkAck, Long> {

    List<OemArtworkAck> findByFactoryIdAndArtworkIdIn(Long factoryId, Collection<Long> artworkIds);

    Optional<OemArtworkAck> findByArtworkIdAndFactoryId(Long artworkId, Long factoryId);
}
